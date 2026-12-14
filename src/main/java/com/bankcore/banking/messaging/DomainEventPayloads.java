package com.bankcore.banking.messaging;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Envelope payload shapes for domain events (JSON body on outbox / Kafka).
 */
public final class DomainEventPayloads {

    private DomainEventPayloads() {
    }

    public record AccountOpened(
            UUID accountId,
            UUID ownerUserId,
            String currency,
            BigDecimal openingBalance,
            Instant occurredAt
    ) {
    }

    public record AccountStatusChanged(
            UUID accountId,
            UUID ownerUserId,
            String newStatus,
            Instant occurredAt
    ) {
    }

    public record TransferPosted(
            UUID transferId,
            UUID initiatedByUserId,
            UUID fromAccountId,
            UUID toAccountId,
            BigDecimal amount,
            String currency,
            Instant occurredAt
    ) {
    }

    public record TransferReversed(
            UUID transferId,
            UUID initiatedByUserId,
            UUID originalTransferId,
            UUID fromAccountId,
            UUID toAccountId,
            BigDecimal amount,
            String currency,
            Instant occurredAt
    ) {
    }
}
