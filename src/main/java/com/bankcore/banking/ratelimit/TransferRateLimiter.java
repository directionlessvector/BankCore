package com.bankcore.banking.ratelimit;

/**
 * Distributed rate limiter for transfer write endpoints.
 * Implementations must be safe under concurrent multi-instance traffic.
 */
public interface TransferRateLimiter {

    /**
     * @return true if the caller may proceed; false when the budget is exhausted
     * @throws RateLimitBackendException when the backend is down and fail-mode is CLOSED
     */
    boolean tryAcquire(String clientKey);
}
