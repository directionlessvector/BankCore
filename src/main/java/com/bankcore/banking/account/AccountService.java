package com.bankcore.banking.account;

import com.bankcore.banking.account.dto.AccountResponse;
import com.bankcore.banking.account.dto.CreateAccountRequest;
import com.bankcore.banking.account.dto.StatementLine;
import com.bankcore.banking.audit.AuditService;
import com.bankcore.banking.common.exception.AccountAccessDeniedException;
import com.bankcore.banking.common.exception.AccountNotFoundException;
import com.bankcore.banking.messaging.DomainEventPayloads;
import com.bankcore.banking.messaging.DomainEventType;
import com.bankcore.banking.messaging.OutboxEventPublisher;
import com.bankcore.banking.transfer.LedgerEntry;
import com.bankcore.banking.transfer.LedgerEntryRepository;
import com.bankcore.banking.transfer.LedgerEntryType;
import com.bankcore.banking.user.AppUser;
import com.bankcore.banking.user.AppUserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;

@Service
public class AccountService {

    private static final int MAX_ACCOUNT_NUMBER_ATTEMPTS = 10;

    private final AccountRepository accountRepository;
    private final AppUserRepository userRepository;
    private final LedgerEntryRepository ledgerEntryRepository;
    private final HouseFundingService houseFundingService;
    private final AuditService auditService;
    private final OutboxEventPublisher outboxEventPublisher;
    private final SecureRandom random = new SecureRandom();

    public AccountService(AccountRepository accountRepository,
                          AppUserRepository userRepository,
                          LedgerEntryRepository ledgerEntryRepository,
                          HouseFundingService houseFundingService,
                          AuditService auditService,
                          OutboxEventPublisher outboxEventPublisher) {
        this.accountRepository = accountRepository;
        this.userRepository = userRepository;
        this.ledgerEntryRepository = ledgerEntryRepository;
        this.houseFundingService = houseFundingService;
        this.auditService = auditService;
        this.outboxEventPublisher = outboxEventPublisher;
    }

    @Transactional
    public AccountResponse createAccount(String username, CreateAccountRequest request) {
        AppUser owner = findUser(username);
        Account customer = Account.customer(owner.getId(), generateAccountNumber(), request.currency());
        accountRepository.save(customer);

        if (request.openingBalance().compareTo(BigDecimal.ZERO) > 0) {
            postOpeningJournal(customer, request.openingBalance());
            customer = accountRepository.findById(customer.getId()).orElseThrow();
        }

        auditService.record("ACCOUNT_OPENED", owner.getId(), "ACCOUNT", customer.getId(),
                "currency=" + customer.getCurrency() + ";opening=" + request.openingBalance());
        Instant occurredAt = Instant.now();
        outboxEventPublisher.enqueue(
                DomainEventType.ACCOUNT_OPENED,
                "ACCOUNT",
                customer.getId(),
                occurredAt,
                new DomainEventPayloads.AccountOpened(
                        customer.getId(),
                        owner.getId(),
                        customer.getCurrency(),
                        request.openingBalance(),
                        occurredAt));
        return AccountResponse.from(customer);
    }

    private void postOpeningJournal(Account customer, BigDecimal amount) {
        Account funding = houseFundingService.requireFundingAccount(customer.getCurrency());

        boolean customerFirst = customer.getId().compareTo(funding.getId()) < 0;
        Account first = accountRepository.findByIdForUpdate(customerFirst ? customer.getId() : funding.getId())
                .orElseThrow();
        Account second = accountRepository.findByIdForUpdate(customerFirst ? funding.getId() : customer.getId())
                .orElseThrow();

        Account lockedCustomer = first.getId().equals(customer.getId()) ? first : second;
        Account lockedFunding = first.getId().equals(funding.getId()) ? first : second;

        lockedFunding.debit(amount);
        lockedCustomer.credit(amount);

        UUID journalId = UUID.randomUUID();
        ledgerEntryRepository.save(LedgerEntry.forOpening(journalId, lockedFunding.getId(), LedgerEntryType.DEBIT, amount));
        ledgerEntryRepository.save(LedgerEntry.forOpening(journalId, lockedCustomer.getId(), LedgerEntryType.CREDIT, amount));
    }

    @Transactional(readOnly = true)
    public List<AccountResponse> listMyAccounts(String username) {
        AppUser owner = findUser(username);
        return accountRepository.findByOwnerId(owner.getId()).stream()
                .filter(a -> a.getAccountKind() == AccountKind.CUSTOMER)
                .map(AccountResponse::from)
                .toList();
    }

    @Transactional(readOnly = true)
    public AccountResponse getMyAccount(String username, UUID accountId) {
        return AccountResponse.from(requireOwnedCustomerAccount(username, accountId));
    }

    @Transactional(readOnly = true)
    public List<StatementLine> statement(String username, UUID accountId) {
        Account account = requireOwnedCustomerAccount(username, accountId);
        return ledgerEntryRepository.findByAccountIdOrderByCreatedAtAsc(account.getId()).stream()
                .map(StatementLine::from)
                .toList();
    }

    @Transactional
    public AccountResponse freeze(String username, UUID accountId) {
        Account account = requireOwnedCustomerAccountForUpdate(username, accountId);
        account.freeze();
        auditService.record("ACCOUNT_FROZEN", account.getOwnerId(), "ACCOUNT", account.getId(), null);
        enqueueAccountStatus(DomainEventType.ACCOUNT_FROZEN, account);
        return AccountResponse.from(account);
    }

    @Transactional
    public AccountResponse unfreeze(String username, UUID accountId) {
        Account account = requireOwnedCustomerAccountForUpdate(username, accountId);
        account.unfreeze();
        auditService.record("ACCOUNT_UNFROZEN", account.getOwnerId(), "ACCOUNT", account.getId(), null);
        enqueueAccountStatus(DomainEventType.ACCOUNT_UNFROZEN, account);
        return AccountResponse.from(account);
    }

    @Transactional
    public AccountResponse close(String username, UUID accountId) {
        // Lock first so a concurrent transfer cannot credit after we observe zero balance.
        Account account = requireOwnedCustomerAccountForUpdate(username, accountId);
        account.close();
        auditService.record("ACCOUNT_CLOSED", account.getOwnerId(), "ACCOUNT", account.getId(), null);
        enqueueAccountStatus(DomainEventType.ACCOUNT_CLOSED, account);
        return AccountResponse.from(account);
    }

    private void enqueueAccountStatus(DomainEventType type, Account account) {
        Instant occurredAt = Instant.now();
        outboxEventPublisher.enqueue(
                type,
                "ACCOUNT",
                account.getId(),
                occurredAt,
                new DomainEventPayloads.AccountStatusChanged(
                        account.getId(),
                        account.getOwnerId(),
                        account.getStatus().name(),
                        occurredAt));
    }

    private Account requireOwnedCustomerAccount(String username, UUID accountId) {
        AppUser owner = findUser(username);
        Account account = accountRepository.findById(accountId)
                .orElseThrow(() -> new AccountNotFoundException(accountId));
        assertOwnedCustomer(owner, account);
        return account;
    }

    private Account requireOwnedCustomerAccountForUpdate(String username, UUID accountId) {
        AppUser owner = findUser(username);
        Account account = accountRepository.findByIdForUpdate(accountId)
                .orElseThrow(() -> new AccountNotFoundException(accountId));
        assertOwnedCustomer(owner, account);
        return account;
    }

    private static void assertOwnedCustomer(AppUser owner, Account account) {
        if (account.getAccountKind() != AccountKind.CUSTOMER || !account.getOwnerId().equals(owner.getId())) {
            throw new AccountAccessDeniedException();
        }
    }

    private AppUser findUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new NoSuchElementException("Authenticated user not found: " + username));
    }

    private String generateAccountNumber() {
        for (int attempt = 0; attempt < MAX_ACCOUNT_NUMBER_ATTEMPTS; attempt++) {
            String candidate = "TR" + String.format("%010d", Math.abs(random.nextLong() % 10_000_000_000L));
            if (!accountRepository.existsByAccountNumber(candidate)) {
                return candidate;
            }
        }
        throw new IllegalStateException("Unable to generate a unique account number");
    }
}
