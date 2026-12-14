package com.bankcore.banking.messaging;

import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * In-process consumer for portfolio demos and ops verification.
 * Downstream services (AML, reconciler, cards) would use the same topic with their own group ids.
 * This consumer only logs; it proves the publish path end-to-end.
 */
@Component
public class DomainEventLoggingConsumer {

    private static final Logger log = LoggerFactory.getLogger(DomainEventLoggingConsumer.class);

    @KafkaListener(
            topics = "${banking.messaging.domain-events-topic:banking.domain-events}",
            groupId = "${spring.application.name:bankcore}-domain-log")
    public void onMessage(ConsumerRecord<String, String> record) {
        String eventType = header(record, "eventType");
        String eventId = header(record, "eventId");
        log.info("Domain event consumed type={} eventId={} partition={} offset={} key={} payload={}",
                eventType,
                eventId,
                record.partition(),
                record.offset(),
                record.key(),
                record.value());
    }

    private static String header(ConsumerRecord<String, String> record, String name) {
        var header = record.headers().lastHeader(name);
        if (header == null) {
            return null;
        }
        return new String(header.value());
    }
}
