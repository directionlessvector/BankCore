package com.bankcore.banking.ratelimit;

import com.bankcore.banking.account.dto.AccountResponse;
import com.bankcore.banking.account.dto.CreateAccountRequest;
import com.bankcore.banking.auth.dto.AuthResponse;
import com.bankcore.banking.auth.dto.RegisterRequest;
import com.bankcore.banking.support.PostgresIntegrationSupport;
import com.bankcore.banking.transfer.dto.TransferRequest;
import com.bankcore.banking.transfer.dto.TransferResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Redis rate limit applies to reverse as well as transfer create.
 */
class TransferReverseRateLimitIT extends PostgresIntegrationSupport {

    @DynamicPropertySource
    static void smallBucket(DynamicPropertyRegistry registry) {
        registry.add("banking.ratelimit.transfer.capacity", () -> "2");
        registry.add("banking.ratelimit.transfer.refill-minutes", () -> "10");
        registry.add("banking.ratelimit.key-prefix", () -> "rl:rev:" + UUID.randomUUID());
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void reverseAlsoCountsAgainstTransferBudget() {
        String token = registerAndGetToken("rlrev-" + UUID.randomUUID().toString().substring(0, 8));
        AccountResponse source = createAccount(token, "USD", "500.00");
        AccountResponse destination = createAccount(token, "USD", "0.00");

        ResponseEntity<TransferResponse> t1 = postTransfer(token, "rev-rl-t1",
                new TransferRequest(source.id(), destination.id(), new BigDecimal("10.00"), "USD"));
        assertThat(t1.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        ResponseEntity<TransferResponse> t2 = postTransfer(token, "rev-rl-t2",
                new TransferRequest(source.id(), destination.id(), new BigDecimal("10.00"), "USD"));
        assertThat(t2.getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // Capacity 2 already spent on creates — reverse is the same budget.
        ResponseEntity<String> reverseBlocked = reverseRaw(token, t1.getBody().id(), "rev-rl-block");
        assertThat(reverseBlocked.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(reverseBlocked.getBody()).contains("rate_limit_exceeded");
    }

    private String registerAndGetToken(String username) {
        RegisterRequest request = new RegisterRequest(username, username + "@example.com", "correct-horse-battery");
        ResponseEntity<AuthResponse> response = restTemplate.postForEntity("/api/auth/register", request, AuthResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().accessToken();
    }

    private AccountResponse createAccount(String token, String currency, String openingBalance) {
        CreateAccountRequest request = new CreateAccountRequest(currency, new BigDecimal(openingBalance));
        ResponseEntity<AccountResponse> response = restTemplate.exchange("/api/accounts", HttpMethod.POST,
                new HttpEntity<>(request, authHeaders(token)), AccountResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody();
    }

    private ResponseEntity<TransferResponse> postTransfer(String token, String idempotencyKey, TransferRequest request) {
        HttpHeaders headers = authHeaders(token);
        headers.add("Idempotency-Key", idempotencyKey);
        return restTemplate.exchange("/api/transfers", HttpMethod.POST, new HttpEntity<>(request, headers),
                TransferResponse.class);
    }

    private ResponseEntity<String> reverseRaw(String token, UUID transferId, String idempotencyKey) {
        HttpHeaders headers = authHeaders(token);
        headers.add("Idempotency-Key", idempotencyKey);
        return restTemplate.exchange("/api/transfers/" + transferId + "/reverse", HttpMethod.POST,
                new HttpEntity<>(headers), String.class);
    }

    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return headers;
    }
}
