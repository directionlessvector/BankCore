package com.bankcore.banking.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.NestedConfigurationProperty;

@ConfigurationProperties(prefix = "banking.ratelimit")
public class RateLimitProperties {

    /**
     * When Redis is unavailable: reject requests (CLOSED) or allow all (OPEN).
     * Banking defaults to CLOSED so a Redis outage cannot open a flood window.
     */
    private FailMode failMode = FailMode.CLOSED;

    /**
     * Key prefix for Redis rate-limit hashes.
     */
    private String keyPrefix = "rl:transfer";

    @NestedConfigurationProperty
    private Bucket transfer = new Bucket();

    public FailMode getFailMode() {
        return failMode;
    }

    public void setFailMode(FailMode failMode) {
        this.failMode = failMode;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix;
    }

    public Bucket getTransfer() {
        return transfer;
    }

    public void setTransfer(Bucket transfer) {
        this.transfer = transfer;
    }

    public enum FailMode {
        CLOSED,
        OPEN
    }

    public static class Bucket {
        private int capacity = 10;
        private int refillMinutes = 1;

        public int getCapacity() {
            return capacity;
        }

        public void setCapacity(int capacity) {
            this.capacity = capacity;
        }

        public int getRefillMinutes() {
            return refillMinutes;
        }

        public void setRefillMinutes(int refillMinutes) {
            this.refillMinutes = refillMinutes;
        }
    }
}
