package com.bankcore.banking.messaging;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.bankcore.banking.common.RequestIdFilter;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.UUID;

/**
 * Appends domain events to the transactional outbox inside the caller's DB transaction.
 * Does not talk to Kafka; {@link OutboxRelay} publishes after commit.
 */
@Service
public class OutboxEventPublisher {

    private final OutboxEventRepository outboxEventRepository;
    private final ObjectMapper objectMapper;

    public OutboxEventPublisher(OutboxEventRepository outboxEventRepository, ObjectMapper objectMapper) {
        this.outboxEventRepository = outboxEventRepository;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public void enqueue(DomainEventType eventType,
                        String aggregateType,
                        UUID aggregateId,
                        Instant occurredAt,
                        Object payload) {
        String json;
        try {
            json = objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Failed to serialize domain event payload for " + eventType, e);
        }
        OutboxEvent event = new OutboxEvent(
                UUID.randomUUID(),
                aggregateType,
                aggregateId.toString(),
                eventType.name(),
                json,
                RequestIdFilter.currentRequestId(),
                occurredAt);
        outboxEventRepository.save(event);
    }
}
