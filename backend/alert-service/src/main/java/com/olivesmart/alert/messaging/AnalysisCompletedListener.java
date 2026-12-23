package com.olivesmart.alert.messaging;

import com.olivesmart.alert.client.AnalysisPriorityClient;
import com.olivesmart.alert.config.AlertProperties;
import com.olivesmart.alert.dto.AnalysisCompletedEvent;
import com.olivesmart.alert.service.AlertIngestionService;
import com.rabbitmq.client.Channel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.core.MessageDeliveryMode;
import org.springframework.amqp.core.MessageProperties;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.amqp.support.AmqpHeaders;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.messaging.handler.annotation.Header;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Manual-ACK RabbitMQ consumer for alert.analysis.completed (analysis.completed.v1).
 * - ACKs ONLY after AlertIngestionService marks the inbox DONE (or confirms already DONE).
 * - Dead-letters permanent errors (malformed event, non-COMPLETED/FAILED analysis).
 * - Performs bounded retries via x-alert-retry-count before dead-lettering transient failures.
 */
@Component
@ConditionalOnProperty(name = "olivesmart.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class AnalysisCompletedListener {

    private static final Logger log = LoggerFactory.getLogger(AnalysisCompletedListener.class);
    private static final String HEADER_RETRY_COUNT = "x-alert-retry-count";

    private final AlertIngestionService ingestionService;
    private final RabbitTemplate rabbitTemplate;
    private final ObjectMapper objectMapper;
    private final AlertProperties properties;
    private final String exchangeName;
    private final String routingKey;

    public AnalysisCompletedListener(
            AlertIngestionService ingestionService,
            RabbitTemplate rabbitTemplate,
            ObjectMapper objectMapper,
            AlertProperties properties,
            @Value("${olivesmart.messaging.exchange:olivesmart.events}") String exchangeName,
            @Value("${olivesmart.messaging.routing-analysis-completed:analysis.completed.v1}") String routingKey
    ) {
        this.ingestionService = ingestionService;
        this.rabbitTemplate = rabbitTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
        this.exchangeName = exchangeName;
        this.routingKey = routingKey;
    }

    @RabbitListener(queues = "${olivesmart.messaging.queue-analysis-completed:alert.analysis.completed}")
    public void onMessage(
            Message message,
            Channel channel,
            @Header(AmqpHeaders.DELIVERY_TAG) long deliveryTag
    ) throws IOException {
        String rawJson = new String(message.getBody(), StandardCharsets.UTF_8);
        try {
            AnalysisCompletedEvent event = objectMapper.readValue(rawJson, AnalysisCompletedEvent.class);
            ingestionService.processEvent(event);
            channel.basicAck(deliveryTag, false);
        } catch (AlertIngestionService.MalformedEventException
                 | AnalysisPriorityClient.NonCompletedAnalysisException ex) {
            log.warn("Rejecting non-retryable analysis.completed.v1 deliveryTag={}: {}",
                    deliveryTag, ex.getMessage());
            channel.basicNack(deliveryTag, false, false);
        } catch (Exception ex) {
            int retries = extractRetryCount(message);
            int maxRetries = Math.max(0, properties.maxDeliveryRetries());
            if (retries < maxRetries) {
                int nextRetry = retries + 1;
                log.warn("Transient error processing deliveryTag={} ({}); republishing retry {}/{}",
                        deliveryTag, ex.getClass().getSimpleName(), nextRetry, maxRetries);
                republishWithRetryHeader(message, nextRetry);
                channel.basicAck(deliveryTag, false);
            } else {
                log.error("Exhausted {} retries for deliveryTag={}; routing to DLQ: {}",
                        maxRetries, deliveryTag, ex.getMessage());
                channel.basicNack(deliveryTag, false, false);
            }
        }
    }

    private void republishWithRetryHeader(Message original, int nextRetry) {
        MessageProperties props = new MessageProperties();
        props.setContentType(MessageProperties.CONTENT_TYPE_JSON);
        props.setContentEncoding(StandardCharsets.UTF_8.name());
        props.setDeliveryMode(MessageDeliveryMode.PERSISTENT);
        if (original.getMessageProperties() != null) {
            props.setMessageId(original.getMessageProperties().getMessageId());
            props.setCorrelationId(original.getMessageProperties().getCorrelationId());
            props.setType(original.getMessageProperties().getType());
        }
        props.setHeader(HEADER_RETRY_COUNT, nextRetry);
        rabbitTemplate.send(exchangeName, routingKey, new Message(original.getBody(), props));
    }

    private static int extractRetryCount(Message message) {
        if (message.getMessageProperties() == null || message.getMessageProperties().getHeaders() == null) {
            return 0;
        }
        Object raw = message.getMessageProperties().getHeaders().get(HEADER_RETRY_COUNT);
        return raw instanceof Number n ? n.intValue() : 0;
    }
}
