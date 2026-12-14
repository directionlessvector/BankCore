package com.bankcore.banking.account;

import com.bankcore.banking.user.AppUser;
import com.bankcore.banking.user.AppUserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

@Service
public class HouseFundingService {

    public static final String SYSTEM_USERNAME = "__system__";

    private final AppUserRepository userRepository;
    private final AccountRepository accountRepository;
    private final PasswordEncoder passwordEncoder;

    public HouseFundingService(AppUserRepository userRepository,
                               AccountRepository accountRepository,
                               PasswordEncoder passwordEncoder) {
        this.userRepository = userRepository;
        this.accountRepository = accountRepository;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public Account requireFundingAccount(String currency) {
        String accountNumber = "FUND-" + currency;
        return accountRepository.findByAccountNumber(accountNumber)
                .orElseGet(() -> createFundingAccountOrLoad(currency, accountNumber));
    }

    private Account createFundingAccountOrLoad(String currency, String accountNumber) {
        try {
            AppUser system = userRepository.findByUsername(SYSTEM_USERNAME)
                    .orElseGet(this::createSystemUserOrLoad);
            Account house = Account.house(system.getId(), accountNumber, currency);
            return accountRepository.save(house);
        } catch (DataIntegrityViolationException race) {
            // Concurrent first open for the same currency (multi-pod cold start).
            return accountRepository.findByAccountNumber(accountNumber)
                    .orElseThrow(() -> race);
        }
    }

    private AppUser createSystemUserOrLoad() {
        try {
            AppUser system = new AppUser(SYSTEM_USERNAME, "system@localhost",
                    passwordEncoder.encode(UUID.randomUUID().toString()));
            return userRepository.save(system);
        } catch (DataIntegrityViolationException race) {
            return userRepository.findByUsername(SYSTEM_USERNAME)
                    .orElseThrow(() -> race);
        }
    }
}
