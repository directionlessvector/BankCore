package com.bankcore.banking.support;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Shared Postgres + Redis + Kafka for all integration tests.
 * Containers start once in a static block (no {@code @Container} lifecycle) so JUnit
 * does not stop/restart infrastructure between IT classes while Spring still
 * reuses a cached application context pointed at old URLs.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class PostgresIntegrationSupport {

    private static final DockerImageName REDIS_IMAGE = DockerImageName.parse("redis:7-alpine");
    /**
     * kafka-native is a lighter broker image; Testcontainers requires an explicit
     * compatibility declaration against the official apache/kafka module contract.
     */
    private static final DockerImageName KAFKA_IMAGE = DockerImageName
            .parse("apache/kafka-native:3.8.0")
            .asCompatibleSubstituteFor("apache/kafka");

    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES;

    static final GenericContainer<?> REDIS;
    static final KafkaContainer KAFKA;

    static {
        POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine");
        POSTGRES.start();

        REDIS = new GenericContainer<>(REDIS_IMAGE).withExposedPorts(6379);
        REDIS.start();

        KAFKA = new KafkaContainer(KAFKA_IMAGE);
        KAFKA.start();
    }

    @DynamicPropertySource
    static void messagingAndRateLimit(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", REDIS::getHost);
        registry.add("spring.data.redis.port", () -> REDIS.getMappedPort(6379));
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        // Scheduler off in IT: tests that need Kafka drive OutboxRelay#processBatch explicitly
        registry.add("banking.messaging.relay-enabled", () -> "false");
    }
}
