package com.olivesmart.alert.messaging;

import org.springframework.amqp.core.Binding;
import org.springframework.amqp.core.BindingBuilder;
import org.springframework.amqp.core.DirectExchange;
import org.springframework.amqp.core.Queue;
import org.springframework.amqp.core.QueueBuilder;
import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Declares durable topic exchange, DLX, alert.analysis.completed queue, and its DLQ
 * matching the exact topology declared by Analysis Service.
 */
@Configuration
@ConditionalOnProperty(name = "olivesmart.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class RabbitConfig {

    @Value("${olivesmart.messaging.exchange:olivesmart.events}")
    private String exchangeName;

    @Value("${olivesmart.messaging.dlx:olivesmart.dlx}")
    private String dlxName;

    @Value("${olivesmart.messaging.queue-analysis-completed:alert.analysis.completed}")
    private String queueAnalysisCompleted;

    @Value("${olivesmart.messaging.routing-analysis-completed:analysis.completed.v1}")
    private String routingAnalysisCompleted;

    @Bean
    public TopicExchange olivesmartEventsExchange() {
        return new TopicExchange(exchangeName, true, false);
    }

    @Bean
    public DirectExchange olivesmartDeadLetterExchange() {
        return new DirectExchange(dlxName, true, false);
    }

    @Bean
    public Queue analysisCompletedQueue() {
        return QueueBuilder.durable(queueAnalysisCompleted)
                .deadLetterExchange(dlxName)
                .deadLetterRoutingKey(queueAnalysisCompleted + ".dlq")
                .build();
    }

    @Bean
    public Queue analysisCompletedDlq() {
        return QueueBuilder.durable(queueAnalysisCompleted + ".dlq").build();
    }

    @Bean
    public Binding analysisCompletedBinding(Queue analysisCompletedQueue, TopicExchange olivesmartEventsExchange) {
        return BindingBuilder.bind(analysisCompletedQueue).to(olivesmartEventsExchange).with(routingAnalysisCompleted);
    }

    @Bean
    public Binding analysisCompletedDlqBinding(Queue analysisCompletedDlq, DirectExchange olivesmartDeadLetterExchange) {
        return BindingBuilder.bind(analysisCompletedDlq).to(olivesmartDeadLetterExchange)
                .with(queueAnalysisCompleted + ".dlq");
    }
}
