package com.olivesmart.analysis.messaging;

import com.olivesmart.analysis.entity.OutboxEventEntity;
import com.olivesmart.analysis.repository.OutboxEventRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.connection.CorrelationData;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Publishes committed outbox_event rows to RabbitMQ using publisher confirms and mandatory returns.
 * Events remain unpublished and retry automatically if RabbitMQ is unavailable or unroutable.
 */
@Component
@ConditionalOnProperty(name = "olivesmart.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class AnalysisOutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(AnalysisOutboxPublisher.class);
    private static final String PRODUCER = "analysis-service";
    private static final String SCHEMA_VERSION = "1.0";

    private final OutboxEventRepository outboxRepository;
    private final RabbitTemplate rabbitTemplate;
    private final String exchangeName;
    private final long confirmTimeoutMs;

    public AnalysisOutboxPublisher(
            OutboxEventRepository outboxRepository,
            RabbitTemplate rabbitTemplate,
            @Value("${olivesmart.messaging.exchange:olivesmart.events}") String exchangeName,
            @Value("${olivesmart.messaging.confirm-timeout-ms:5000}") long confirmTimeoutMs
    ) {
        this.outboxRepository = outboxRepository;
        this.rabbitTemplate = rabbitTemplate;
        this.exchangeName = exchangeName;
        this.confirmTimeoutMs = confirmTimeoutMs;
    }

    @Scheduled(fixedDelayString = "${olivesmart.messaging.outbox-poll-ms:2000}")
    public void scheduledPublish() {
        publishPendingBatch();
    }

    @Transactional
    public int publishPendingBatch() {
        List<OutboxEventEntity> pending = outboxRepository.findByPublishedAtIsNullOrderByCreatedAtAsc(PageRequest.of(0, 50));
        int published = 0;
        for (OutboxEventEntity event : pending) {
            String error = publishSingle(event);
            if (error == null) {
                event.setPublishedAt(Instant.now());
                event.setLastError(null);
                outboxRepository.save(event);
                published++;
            } else {
                event.setRetryCount(event.getRetryCount() + 1);
                event.setLastError(error);
                outboxRepository.save(event);
            }
        }
        return published;
    }

    private String publishSingle(OutboxEventEntity event) {
        try {
            String envelopeJson = buildEnvelopeJson(event);
            MessageProperties props = new MessageProperties();
            props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
            props.setContentEncoding(StandardCharsets.UTF_8.name());
            props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
            props.setMessageId(event.getId().toString());
            props.setCorrelationId(event.getCorrelationId() != null ? event.getCorrelationId() : event.getAggregateId().toString());
            props.setType(event.getEventType());

            Message msg = new Message(envelopeJson.getBytes(StandardCharsets.UTF_8), props);
            CorrelationData correlation = new CorrelationData(event.getId().toString());

            rabbitTemplate.send(exchangeName, event.getRoutingKey(), msg, correlation);
            CorrelationData.Confirm confirm = correlation.getFuture().get(confirmTimeoutMs, TimeUnit.MILLISECONDS);
            if (confirm == null || !confirm.ack()) {
                String reason = confirm != null ? confirm.reason() : "null confirm";
                log.warn("RabbitMQ NACK for outbox event {} ({}): {}", event.getId(), event.getEventType(), reason);
                return "Broker NACK: " + reason;
            }
            if (correlation.getReturned() != null) {
                String reason = "Unroutable message: " + correlation.getReturned().getReplyCode()
                        + " " + correlation.getReturned().getReplyText();
                log.warn("RabbitMQ returned outbox event {} ({}): {}", event.getId(), event.getEventType(), reason);
                return reason;
            }
            return null;
        } catch (Exception ex) {
            log.warn("Failed to publish outbox event {} ({}): {}",
                    event.getId(), event.getEventType(), ex.getClass().getSimpleName());
            return ex.getClass().getSimpleName() + ": " + (ex.getMessage() == null ? "publish error" : ex.getMessage());
        }
    }

    public static String buildEnvelopeJson(OutboxEventEntity event) {
        String payload = (event.getPayload() == null || event.getPayload().isBlank()) ? "{}" : event.getPayload();
        String corr = event.getCorrelationId() != null ? event.getCorrelationId() : event.getAggregateId().toString();
        return "{"
                + "\"eventId\":\"" + event.getId() + "\","
                + "\"eventType\":\"" + escape(event.getEventType()) + "\","
                + "\"schemaVersion\":\"" + SCHEMA_VERSION + "\","
                + "\"occurredAt\":\"" + event.getCreatedAt() + "\","
                + "\"correlationId\":\"" + escape(corr) + "\","
                + "\"producer\":\"" + PRODUCER + "\","
                + "\"payload\":" + payload
                + "}";
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
