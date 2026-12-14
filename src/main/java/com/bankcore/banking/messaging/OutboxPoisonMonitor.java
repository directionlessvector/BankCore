package com.bankcore.banking.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Surfaces poison outbox rows (hit max publish attempts) so operators notice
 * without a full admin API surface.
 */
@Component
public class OutboxPoisonMonitor {

    private static final Logger log = LoggerFactory.getLogger(OutboxPoisonMonitor.class);

    private final OutboxEventRepository outboxEventRepository;
    private final MessagingProperties properties;

    public OutboxPoisonMonitor(OutboxEventRepository outboxEventRepository,
                               MessagingProperties properties) {
        this.outboxEventRepository = outboxEventRepository;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${banking.messaging.poison-check-delay-ms:60000}")
    public void checkPoison() {
        if (!properties.isRelayEnabled()) {
            return;
        }
        long poison = outboxEventRepository
                .countByPublishedAtIsNullAndPublishAttemptsGreaterThanEqual(properties.getMaxPublishAttempts());
        if (poison > 0) {
            long pending = outboxEventRepository.countByPublishedAtIsNull();
            log.error("Outbox poison/backlog: poisonRows={} unpublishedTotal={} maxAttempts={}",
                    poison, pending, properties.getMaxPublishAttempts());
        }
    }
}
