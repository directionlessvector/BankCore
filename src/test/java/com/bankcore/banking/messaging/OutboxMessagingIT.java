package com.bankcore.banking.messaging;

import com.bankcore.banking.account.dto.AccountResponse;
import com.bankcore.banking.account.dto.CreateAccountRequest;
import com.bankcore.banking.auth.dto.AuthResponse;
import com.bankcore.banking.auth.dto.RegisterRequest;
import com.bankcore.banking.support.PostgresIntegrationSupport;
import com.bankcore.banking.transfer.dto.TransferRequest;
import com.bankcore.banking.transfer.dto.TransferResponse;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.ConsumerRecords;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Transfer business TX writes outbox; relay publishes to Kafka (at-least-once).
 */
class OutboxMessagingIT extends PostgresIntegrationSupport {

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private OutboxEventRepository outboxEventRepository;

    @Autowired
    private OutboxRelay outboxRelay;

    @Value("${spring.kafka.bootstrap-servers}")
    private String bootstrapServers;

    @Value("${banking.messaging.domain-events-topic}")
    private String domainTopic;

    @Test
    void transferEnqueuesOutboxRowAndRelayPublishesToKafka() {
        String token = registerAndGetToken("outbox-" + UUID.randomUUID().toString().substring(0, 8));
        AccountResponse source = createAccount(token, "USD", "300.00");
        AccountResponse destination = createAccount(token, "USD", "0.00");

        TransferRequest transferRequest = new TransferRequest(
                source.id(), destination.id(), new BigDecimal("40.00"), "USD");
        ResponseEntity<TransferResponse> transfer = postTransfer(token, "outbox-key-1", transferRequest);
        assertThat(transfer.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        UUID transferId = transfer.getBody().id();

        List<OutboxEvent> pending = outboxEventRepository.findAll().stream()
                .filter(e -> e.getPublishedAt() == null)
                .filter(e -> DomainEventType.TRANSFER_POSTED.name().equals(e.getEventType()))
                .filter(e -> transferId.toString().equals(e.getAggregateId()))
                .toList();
        assertThat(pending).as("outbox row must sit unpublished until relay runs").isNotEmpty();

        try (KafkaConsumer<String, String> consumer = testConsumer()) {
            consumer.subscribe(Collections.singletonList(domainTopic));
            // Join group / assign partitions
            consumer.poll(Duration.ofMillis(500));

            int published = outboxRelay.processBatch();
            assertThat(published).isGreaterThanOrEqualTo(1);

            boolean found = false;
            long deadline = System.currentTimeMillis() + 15_000;
            while (System.currentTimeMillis() < deadline && !found) {
                ConsumerRecords<String, String> records = consumer.poll(Duration.ofMillis(500));
                for (ConsumerRecord<String, String> record : records) {
                    var typeHeader = record.headers().lastHeader("eventType");
                    var aggregateHeader = record.headers().lastHeader("aggregateId");
                    if (typeHeader != null
                            && DomainEventType.TRANSFER_POSTED.name().equals(new String(typeHeader.value()))
                            && aggregateHeader != null
                            && transferId.toString().equals(new String(aggregateHeader.value()))) {
                        found = true;
                        assertThat(record.value()).contains(transferId.toString());
                        break;
                    }
                }
            }
            assertThat(found).as("Kafka must receive TRANSFER_POSTED for this transfer").isTrue();
        }

        OutboxEvent publishedRow = outboxEventRepository.findAll().stream()
                .filter(e -> transferId.toString().equals(e.getAggregateId()))
                .filter(e -> DomainEventType.TRANSFER_POSTED.name().equals(e.getEventType()))
                .findFirst()
                .orElseThrow();
        assertThat(publishedRow.getPublishedAt()).isNotNull();
    }

    private KafkaConsumer<String, String> testConsumer() {
        Map<String, Object> props = new HashMap<>();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrapServers);
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "outbox-it-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        props.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, true);
        return new KafkaConsumer<>(props);
    }

    private String registerAndGetToken(String username) {
        RegisterRequest request = new RegisterRequest(username, username + "@example.com", "correct-horse-battery");
        ResponseEntity<AuthResponse> response = restTemplate.postForEntity("/api/auth/register", request, AuthResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody().accessToken();
    }

    private AccountResponse createAccount(String token, String currency, String openingBalance) {
        CreateAccountRequest request = new CreateAccountRequest(currency, new BigDecimal(openingBalance));
        ResponseEntity<AccountResponse> response = restTemplate.exchange("/api/accounts", HttpMethod.POST,
                new HttpEntity<>(request, authHeaders(token)), AccountResponse.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return response.getBody();
    }

    private ResponseEntity<TransferResponse> postTransfer(String token, String idempotencyKey, TransferRequest request) {
        HttpHeaders headers = authHeaders(token);
        headers.add("Idempotency-Key", idempotencyKey);
        return restTemplate.exchange("/api/transfers", HttpMethod.POST, new HttpEntity<>(request, headers), TransferResponse.class);
    }

    private HttpHeaders authHeaders(String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        return headers;
    }
}
