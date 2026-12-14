package com.bankcore.banking.messaging;

/**
 * Domain event types published to {@code banking.domain-events}.
 * Names align with existing audit_event event_type values for operators.
 */
public enum DomainEventType {
    ACCOUNT_OPENED,
    ACCOUNT_FROZEN,
    ACCOUNT_UNFROZEN,
    ACCOUNT_CLOSED,
    TRANSFER_POSTED,
    TRANSFER_REVERSED
}
