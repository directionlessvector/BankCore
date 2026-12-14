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
 * Redis-backed transfer rate limit: capacity is global per user across instances.
 * Test uses a tiny bucket so the N+1st POST is 429 without hammering a large window.
 */
class TransferRateLimitIT extends PostgresIntegrationSupport {

    @DynamicPropertySource
    static void smallBucket(DynamicPropertyRegistry registry) {
        registry.add("banking.ratelimit.transfer.capacity", () -> "3");
        registry.add("banking.ratelimit.transfer.refill-minutes", () -> "10");
        registry.add("banking.ratelimit.key-prefix", () -> "rl:it:" + UUID.randomUUID());
    }

    @Autowired
    private TestRestTemplate restTemplate;

    @Test
    void fourthTransferWriteInWindowIsRejected() {
        String token = registerAndGetToken("rl-" + UUID.randomUUID().toString().substring(0, 8));
        AccountResponse source = createAccount(token, "USD", "1000.00");
        AccountResponse destination = createAccount(token, "USD", "0.00");

        for (int i = 0; i < 3; i++) {
            ResponseEntity<TransferResponse> ok = postTransfer(token, "rl-key-" + i,
                    new TransferRequest(source.id(), destination.id(), new BigDecimal("1.00"), "USD"));
            assertThat(ok.getStatusCode())
                    .as("attempt %s should succeed", i + 1)
                    .isEqualTo(HttpStatus.CREATED);
        }

        ResponseEntity<String> blocked = postTransferRaw(token, "rl-key-blocked",
                new TransferRequest(source.id(), destination.id(), new BigDecimal("1.00"), "USD"));
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(blocked.getBody()).contains("rate_limit_exceeded");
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

    private ResponseEntity<String> postTransferRaw(String token, String idempotencyKey, TransferRequest request) {
        HttpHeaders headers = authHeaders(token);
        headers.add("Idempotency-Key", idempotencyKey);
        return restTemplate.exchange("/api/transfers", HttpMethod.POST, new HttpEntity<>(request, headers),
                String.class);
    }

    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return headers;
    }
}
