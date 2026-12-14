package com.bankcore.banking.messaging;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.annotation.EnableKafka;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableKafka
@EnableScheduling
public class MessagingConfig {

    @Bean
    public NewTopic bankingDomainEventsTopic(MessagingProperties properties) {
        return TopicBuilder.name(properties.getDomainEventsTopic())
                .partitions(3)
                .replicas(1)
                .build();
    }
}
