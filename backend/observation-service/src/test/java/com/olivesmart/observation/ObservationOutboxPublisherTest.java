package com.olivesmart.observation;

import com.olivesmart.observation.messaging.ObservationOutboxPublisher;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;

@SpringBootTest
@ActiveProfiles("test")
class ObservationOutboxPublisherTest {

    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private ObjectMapper objectMapper;

    @BeforeEach
    void cleanOutbox() {
        jdbcTemplate.execute("DELETE FROM olivesmart.observation_outbox");
    }

    private UUID ensureTestDatasetVersion() {
        UUID areaId = UUID.fromString("00000000-0000-4000-8000-000000000001");
        UUID datasetId = UUID.randomUUID();
        String uniqueSha = (UUID.randomUUID().toString().replace("-", "")
                + UUID.randomUUID().toString().replace("-", ""));
        jdbcTemplate.update("""
                INSERT INTO olivesmart.dataset_version (id, area_id, status, from_year, to_year, sha256)
                VALUES (?, ?, 'READY', 2020, 2024, ?)
                """, datasetId, areaId, uniqueSha);
        return datasetId;
    }

    @Test
    void publishesStandardEnvelopeAndMarksPublishedOnBrokerAck() throws Exception {
        UUID eventId = UUID.randomUUID();
        UUID datasetId = ensureTestDatasetVersion();
        jdbcTemplate.update("""
                INSERT INTO olivesmart.observation_outbox (id, event_type, dataset_version_id, payload)
                VALUES (?, 'dataset.imported.v1', ?, CAST(? AS jsonb))
                """,
                eventId, datasetId,
                "{\"datasetVersion\":\"" + datasetId + "\",\"rows\":100,\"weatherDays\":1949}");

        AtomicReference<Message> captured = new AtomicReference<>();
        RabbitTemplate rabbitTemplate = mock(RabbitTemplate.class);
        doAnswer(inv -> {
            captured.set(inv.getArgument(2));
            CorrelationData cd = inv.getArgument(3);
            cd.getFuture().complete(new CorrelationData.Confirm(true, null));
            return null;
        }).when(rabbitTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        ObservationOutboxPublisher publisher = new ObservationOutboxPublisher(
                jdbcTemplate, rabbitTemplate, "olivesmart.events", 5000);
        publisher.publishPendingBatch();

        assertThat(captured.get()).isNotNull();
        JsonNode envelope = objectMapper.readTree(new String(captured.get().getBody(), StandardCharsets.UTF_8));
        assertThat(envelope.get("eventId").asText()).isEqualTo(eventId.toString());
        assertThat(envelope.get("eventType").asText()).isEqualTo("dataset.imported.v1");
        assertThat(envelope.get("schemaVersion").asText()).isEqualTo("1.0");
        assertThat(envelope.get("producer").asText()).isEqualTo("observation-service");
        assertThat(envelope.get("payload").get("weatherDays").asInt()).isEqualTo(1949);

        Integer unpublished = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM olivesmart.observation_outbox WHERE id = ? AND published_at IS NULL",
                Integer.class, eventId);
        assertThat(unpublished).isZero();
    }

    @Test
    void retainsUnpublishedRowWhenBrokerUnavailableOrReturnsMessage() {
        UUID eventId = UUID.randomUUID();
        UUID datasetId = ensureTestDatasetVersion();
        jdbcTemplate.update("""
                INSERT INTO olivesmart.observation_outbox (id, event_type, dataset_version_id, payload)
                VALUES (?, 'dataset.imported.v1', ?, CAST(? AS jsonb))
                """,
                eventId, datasetId, "{\"datasetVersion\":\"" + datasetId + "\"}");

        RabbitTemplate failingTemplate = mock(RabbitTemplate.class);
        doThrow(new AmqpException("Broker down"))
                .when(failingTemplate).send(anyString(), anyString(), any(Message.class), any(CorrelationData.class));

        ObservationOutboxPublisher publisher = new ObservationOutboxPublisher(
                jdbcTemplate, failingTemplate, "olivesmart.events", 5000);
        publisher.publishPendingBatch();

        Integer unpublished = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM olivesmart.observation_outbox WHERE id = ? AND published_at IS NULL",
                Integer.class, eventId);
        assertThat(unpublished).isEqualTo(1);
    }
}
