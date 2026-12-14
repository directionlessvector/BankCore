package com.bankcore.banking.ratelimit;

public class RateLimitBackendException extends RuntimeException {

    public RateLimitBackendException(String message, Throwable cause) {
        super(message, cause);
    }
}
