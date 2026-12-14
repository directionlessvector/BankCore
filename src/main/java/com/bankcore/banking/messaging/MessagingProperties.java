package com.bankcore.banking.messaging;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "banking.messaging")
public class MessagingProperties {

    /**
     * Kafka topic for all banking domain events (type is in headers + payload).
     */
    private String domainEventsTopic = "banking.domain-events";

    /**
     * When false, the scheduler does not tick (manual {@link OutboxRelay#processBatch()} still works).
     * Integration tests disable this to avoid races with explicit relay calls.
     */
    private boolean relayEnabled = true;

    /**
     * Relay poll interval in milliseconds.
     */
    private long relayFixedDelayMs = 500;

    /**
     * Max outbox rows claimed per relay tick.
     */
    private int relayBatchSize = 50;

    /**
     * Stop retrying after this many failed publish attempts (leave for operator review).
     */
    private int maxPublishAttempts = 25;

    /**
     * Reclaim claimed-but-unpublished rows older than this many seconds
     * (crashed relay or broker hang after claim).
     */
    private int claimStaleSeconds = 60;

    public String getDomainEventsTopic() {
        return domainEventsTopic;
    }

    public void setDomainEventsTopic(String domainEventsTopic) {
        this.domainEventsTopic = domainEventsTopic;
    }

    public boolean isRelayEnabled() {
        return relayEnabled;
    }

    public void setRelayEnabled(boolean relayEnabled) {
        this.relayEnabled = relayEnabled;
    }

    public long getRelayFixedDelayMs() {
        return relayFixedDelayMs;
    }

    public void setRelayFixedDelayMs(long relayFixedDelayMs) {
        this.relayFixedDelayMs = relayFixedDelayMs;
    }

    public int getRelayBatchSize() {
        return relayBatchSize;
    }

    public void setRelayBatchSize(int relayBatchSize) {
        this.relayBatchSize = relayBatchSize;
    }

    public int getMaxPublishAttempts() {
        return maxPublishAttempts;
    }

    public void setMaxPublishAttempts(int maxPublishAttempts) {
        this.maxPublishAttempts = maxPublishAttempts;
    }

    public int getClaimStaleSeconds() {
        return claimStaleSeconds;
    }

    public void setClaimStaleSeconds(int claimStaleSeconds) {
        this.claimStaleSeconds = claimStaleSeconds;
    }
}
