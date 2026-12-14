package com.bankcore.banking.messaging;

import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.internals.RecordHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Two-phase transactional outbox relay.
 * <ol>
 *   <li>Short DB TX: claim rows ({@code claimed_at}) with {@code FOR UPDATE SKIP LOCKED}</li>
 *   <li>Kafka publish <em>outside</em> any DB transaction (no long-held row locks)</li>
 *   <li>Short DB TX per event: mark published or clear claim + record failure</li>
 * </ol>
 * Delivery is at-least-once; consumers must de-duplicate on header {@code eventId}.
 * Aggregate id is the Kafka partition key (original transfer id for reversals).
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);

    private final OutboxEventRepository outboxEventRepository;
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final MessagingProperties properties;
    private final TransactionTemplate transactionTemplate;

    public OutboxRelay(OutboxEventRepository outboxEventRepository,
                       KafkaTemplate<String, String> kafkaTemplate,
                       MessagingProperties properties,
                       PlatformTransactionManager transactionManager) {
        this.outboxEventRepository = outboxEventRepository;
        this.kafkaTemplate = kafkaTemplate;
        this.properties = properties;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    @Scheduled(fixedDelayString = "${banking.messaging.relay-fixed-delay-ms:500}")
    public void relay() {
        if (!properties.isRelayEnabled()) {
            return;
        }
        processBatch();
    }

    /**
     * Claims a batch, publishes to Kafka outside the claim TX, then marks rows.
     *
     * @return number of events successfully published in this tick
     */
    public int processBatch() {
        List<OutboxEvent> claimed = claimBatch();
        if (claimed.isEmpty()) {
            return 0;
        }

        int published = 0;
        for (OutboxEvent snapshot : claimed) {
            try {
                publishOne(snapshot);
                markPublished(snapshot.getId());
                published++;
            } catch (Exception ex) {
                log.warn("Outbox publish failed id={} type={} attempts={}",
                        snapshot.getId(), snapshot.getEventType(), snapshot.getPublishAttempts() + 1, ex);
                markFailed(snapshot.getId(), ex.getMessage());
            }
        }
        if (published > 0) {
            log.debug("Outbox relay published {} event(s)", published);
        }
        return published;
    }

    private List<OutboxEvent> claimBatch() {
        List<OutboxEvent> claimed = transactionTemplate.execute(status -> {
            Instant staleBefore = Instant.now().minusSeconds(Math.max(1, properties.getClaimStaleSeconds()));
            List<OutboxEvent> batch = outboxEventRepository.claimUnpublished(
                    properties.getRelayBatchSize(),
                    properties.getMaxPublishAttempts(),
                    staleBefore);
            if (batch.isEmpty()) {
                return List.of();
            }
            List<OutboxEvent> result = new ArrayList<>(batch.size());
            for (OutboxEvent event : batch) {
                event.markClaimed();
                result.add(outboxEventRepository.save(event));
            }
            return result;
        });
        return claimed == null ? List.of() : claimed;
    }

    private void markPublished(UUID eventId) {
        transactionTemplate.executeWithoutResult(status -> {
            Optional<OutboxEvent> found = outboxEventRepository.findById(eventId);
            if (found.isEmpty()) {
                return;
            }
            OutboxEvent event = found.get();
            if (event.getPublishedAt() != null) {
                return;
            }
            event.markPublished();
            outboxEventRepository.save(event);
        });
    }

    private void markFailed(UUID eventId, String error) {
        transactionTemplate.executeWithoutResult(status -> {
            Optional<OutboxEvent> found = outboxEventRepository.findById(eventId);
            if (found.isEmpty()) {
                return;
            }
            OutboxEvent event = found.get();
            if (event.getPublishedAt() != null) {
                return;
            }
            event.markFailed(error);
            outboxEventRepository.save(event);
        });
    }

    private void publishOne(OutboxEvent event) throws Exception {
        String topic = properties.getDomainEventsTopic();
        ProducerRecord<String, String> record = new ProducerRecord<>(
                topic,
                event.getAggregateId(),
                event.getPayload());
        record.headers().add(new RecordHeader("eventId", event.getId().toString().getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("eventType", event.getEventType().getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("aggregateType", event.getAggregateType().getBytes(StandardCharsets.UTF_8)));
        record.headers().add(new RecordHeader("aggregateId", event.getAggregateId().getBytes(StandardCharsets.UTF_8)));
        if (event.getRequestId() != null) {
            record.headers().add(new RecordHeader("requestId", event.getRequestId().getBytes(StandardCharsets.UTF_8)));
        }
        kafkaTemplate.send(record).get(10, TimeUnit.SECONDS);
    }
}
