package com.bankcore.banking.ratelimit;

import com.bankcore.banking.account.dto.AccountResponse;
import com.bankcore.banking.account.dto.CreateAccountRequest;
import com.bankcore.banking.auth.dto.AuthResponse;
import com.bankcore.banking.auth.dto.RegisterRequest;
import com.bankcore.banking.support.PostgresIntegrationSupport;
import com.bankcore.banking.transfer.dto.TransferRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Fail-closed: when the rate-limit backend throws, transfer writes are 503.
 * Uses a mock limiter (property overrides of shared Testcontainers Redis are unreliable
 * against the parent DynamicPropertySource / context cache).
 */
class RateLimitFailClosedIT extends PostgresIntegrationSupport {

    @MockBean
    private TransferRateLimiter transferRateLimiter;

    @Autowired
    private TestRestTemplate restTemplate;

    @BeforeEach
    void backendDown() {
        when(transferRateLimiter.tryAcquire(anyString()))
                .thenThrow(new RateLimitBackendException("down", new RuntimeException("redis-down")));
    }

    @Test
    void transferWriteReturns503WhenRateLimitBackendIsDown() {
        String token = registerAndGetToken("rlfail-" + UUID.randomUUID().toString().substring(0, 8));
        AccountResponse source = createAccount(token, "USD", "100.00");
        AccountResponse destination = createAccount(token, "USD", "0.00");

        HttpHeaders headers = authHeaders(token);
        headers.add("Idempotency-Key", "fail-closed-1");
        ResponseEntity<String> response = restTemplate.exchange(
                "/api/transfers",
                HttpMethod.POST,
                new HttpEntity<>(
                        new TransferRequest(source.id(), destination.id(), new BigDecimal("1.00"), "USD"),
                        headers),
                String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(response.getBody()).contains("rate_limit_unavailable");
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

    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return headers;
    }
}
