package com.olivesmart.observation.messaging;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Polls committed rows from olivesmart.observation_outbox and publishes them to RabbitMQ
 * inside the standard OliveSmart event envelope using publisher confirms and mandatory returns.
 * Marks published_at ONLY after broker confirmation succeeds and the message is routable.
 */
@Component
@ConditionalOnProperty(name = "olivesmart.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class ObservationOutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(ObservationOutboxPublisher.class);
    private static final String PRODUCER = "observation-service";
    private static final String SCHEMA_VERSION = "1.0";

    private final JdbcTemplate jdbc;
    private final RabbitTemplate rabbitTemplate;
    private final String exchangeName;
    private final long confirmTimeoutMs;

    private record OutboxRow(UUID id, String eventType, UUID datasetVersionId, String payloadJson, Instant createdAt) {}

    public ObservationOutboxPublisher(
            JdbcTemplate jdbc,
            RabbitTemplate rabbitTemplate,
            @Value("${olivesmart.messaging.exchange:olivesmart.events}") String exchangeName,
            @Value("${olivesmart.messaging.confirm-timeout-ms:5000}") long confirmTimeoutMs
    ) {
        this.jdbc = jdbc;
        this.rabbitTemplate = rabbitTemplate;
        this.exchangeName = exchangeName;
        this.confirmTimeoutMs = confirmTimeoutMs;
    }

    @Scheduled(fixedDelayString = "${olivesmart.messaging.outbox-poll-ms:3000}")
    public void publishPending() {
        publishPendingBatch();
    }

    public int publishPendingBatch() {
        List<OutboxRow> rows = jdbc.query("""
            SELECT id, event_type, dataset_version_id, payload::text AS payload_json, created_at
            FROM observation_outbox
            WHERE published_at IS NULL
            ORDER BY created_at ASC
            LIMIT 50
            """,
            (rs, rowNum) -> {
                OffsetDateTime created = rs.getObject("created_at", OffsetDateTime.class);
                return new OutboxRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("event_type"),
                        rs.getObject("dataset_version_id", UUID.class),
                        rs.getString("payload_json"),
                        created == null ? Instant.now() : created.toInstant()
                );
            }
        );

        int published = 0;
        for (OutboxRow row : rows) {
            if (publishSingle(row)) {
                jdbc.update("UPDATE observation_outbox SET published_at = now() WHERE id = ? AND published_at IS NULL",
                        row.id());
                published++;
            }
        }
        return published;
    }

    private boolean publishSingle(OutboxRow row) {
        try {
            String envelopeJson = buildEnvelopeJson(row);
            MessageProperties props = new MessageProperties();
            props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
            props.setContentEncoding(StandardCharsets.UTF_8.name());
            props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            props.setMessageId(row.id().toString());
            props.setCorrelationId(row.datasetVersionId().toString());
            props.setType(row.eventType());

            Message message = new Message(envelopeJson.getBytes(StandardCharsets.UTF_8), props);
            CorrelationData correlation = new CorrelationData(row.id().toString());

            rabbitTemplate.send(exchangeName, row.eventType(), message, correlation);
            CorrelationData.Confirm confirm = correlation.getFuture().get(confirmTimeoutMs, TimeUnit.MILLISECONDS);
            if (confirm == null || !confirm.ack()) {
                log.warn("RabbitMQ NACK for outbox event {} ({}): {}",
                        row.id(), row.eventType(), confirm != null ? confirm.reason() : "null confirm");
                return false;
            }
            if (correlation.getReturned() != null) {
                log.warn("RabbitMQ returned unroutable outbox event {} ({}): replyCode={} replyText={}",
                        row.id(), row.eventType(),
                        correlation.getReturned().getReplyCode(),
                        correlation.getReturned().getReplyText());
                return false;
            }
            return true;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            log.warn("Interrupted while publishing observation outbox event {} ({})",
                    row.id(), row.eventType());
            return false;
        } catch (Exception ex) {
            log.warn("Failed to publish observation outbox event {} ({}): {}",
                    row.id(), row.eventType(), ex.getClass().getSimpleName());
            return false;
        }
    }

    static String buildEnvelopeJson(OutboxRow row) {
        String payload = (row.payloadJson() == null || row.payloadJson().isBlank()) ? "{}" : row.payloadJson();
        return "{"
                + "\"eventId\":\"" + row.id() + "\","
                + "\"eventType\":\"" + escape(row.eventType()) + "\","
                + "\"schemaVersion\":\"" + SCHEMA_VERSION + "\","
                + "\"occurredAt\":\"" + row.createdAt() + "\","
                + "\"correlationId\":\"" + row.datasetVersionId() + "\","
                + "\"producer\":\"" + PRODUCER + "\","
                + "\"payload\":" + payload
                + "}";
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
