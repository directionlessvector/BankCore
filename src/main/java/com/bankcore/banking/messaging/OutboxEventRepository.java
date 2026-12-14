package com.bankcore.banking.messaging;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claim unpublished (or stale-claimed) rows for a short write transaction.
     * SKIP LOCKED allows concurrent relays; stale claims are reclaimable after timeout.
     */
    @Query(value = """
            SELECT * FROM outbox_events
            WHERE published_at IS NULL
              AND publish_attempts < :maxAttempts
              AND (claimed_at IS NULL OR claimed_at < :staleBefore)
            ORDER BY created_at
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<OutboxEvent> claimUnpublished(@Param("batchSize") int batchSize,
                                       @Param("maxAttempts") int maxAttempts,
                                       @Param("staleBefore") Instant staleBefore);

    long countByPublishedAtIsNull();

    long countByPublishedAtIsNullAndPublishAttemptsGreaterThanEqual(int minAttempts);
}
