package com.olivesmart.analysis.messaging;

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
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Declares durable topic exchange, dead-letter exchange, durable queues, DLQs,
 * and routing bindings for OliveSmart asynchronous events.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "olivesmart.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class RabbitConfig {

    public static final String RK_DATASET_IMPORTED = "dataset.imported.v1";
    public static final String RK_ANALYSIS_REQUESTED = "analysis.requested.v1";
    public static final String RK_ANALYSIS_COMPLETED = "analysis.completed.v1";
    public static final String RK_ANALYSIS_FAILED = "analysis.failed.v1";

    @Value("${olivesmart.messaging.exchange:olivesmart.events}")
    private String exchangeName;

    @Value("${olivesmart.messaging.dlx:olivesmart.dlx}")
    private String dlxName;

    @Value("${olivesmart.messaging.queue-dataset-imported:analysis.dataset.imported}")
    private String queueDatasetImported;

    @Value("${olivesmart.messaging.queue-analysis-requested:ml.analysis.requested}")
    private String queueAnalysisRequested;

    @Value("${olivesmart.messaging.queue-analysis-completed:alert.analysis.completed}")
    private String queueAnalysisCompleted;

    @Value("${olivesmart.messaging.queue-analysis-failed:ops.analysis.failed}")
    private String queueAnalysisFailed;

    @Bean
    public TopicExchange olivesmartEventsExchange() {
        return new TopicExchange(exchangeName, true, false);
    }

    @Bean
    public DirectExchange olivesmartDeadLetterExchange() {
        return new DirectExchange(dlxName, true, false);
    }

    @Bean
    public Queue datasetImportedQueue() {
        return QueueBuilder.durable(queueDatasetImported)
                .deadLetterExchange(dlxName)
                .deadLetterRoutingKey(queueDatasetImported + ".dlq")
                .build();
    }

    @Bean
    public Queue datasetImportedDlq() {
        return QueueBuilder.durable(queueDatasetImported + ".dlq").build();
    }

    @Bean
    public Queue analysisRequestedQueue() {
        return QueueBuilder.durable(queueAnalysisRequested)
                .deadLetterExchange(dlxName)
                .deadLetterRoutingKey(queueAnalysisRequested + ".dlq")
                .build();
    }

    @Bean
    public Queue analysisRequestedDlq() {
        return QueueBuilder.durable(queueAnalysisRequested + ".dlq").build();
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
    public Queue analysisFailedQueue() {
        return QueueBuilder.durable(queueAnalysisFailed)
                .deadLetterExchange(dlxName)
                .deadLetterRoutingKey(queueAnalysisFailed + ".dlq")
                .build();
    }

    @Bean
    public Queue analysisFailedDlq() {
        return QueueBuilder.durable(queueAnalysisFailed + ".dlq").build();
    }

    @Bean
    public Binding datasetImportedBinding(Queue datasetImportedQueue, TopicExchange olivesmartEventsExchange) {
        return BindingBuilder.bind(datasetImportedQueue).to(olivesmartEventsExchange).with(RK_DATASET_IMPORTED);
    }

    @Bean
    public Binding datasetImportedDlqBinding(Queue datasetImportedDlq, DirectExchange olivesmartDeadLetterExchange) {
        return BindingBuilder.bind(datasetImportedDlq).to(olivesmartDeadLetterExchange).with(queueDatasetImported + ".dlq");
    }

    @Bean
    public Binding analysisRequestedBinding(Queue analysisRequestedQueue, TopicExchange olivesmartEventsExchange) {
        return BindingBuilder.bind(analysisRequestedQueue).to(olivesmartEventsExchange).with(RK_ANALYSIS_REQUESTED);
    }

    @Bean
    public Binding analysisRequestedDlqBinding(Queue analysisRequestedDlq, DirectExchange olivesmartDeadLetterExchange) {
        return BindingBuilder.bind(analysisRequestedDlq).to(olivesmartDeadLetterExchange).with(queueAnalysisRequested + ".dlq");
    }

    @Bean
    public Binding analysisCompletedBinding(Queue analysisCompletedQueue, TopicExchange olivesmartEventsExchange) {
        return BindingBuilder.bind(analysisCompletedQueue).to(olivesmartEventsExchange).with(RK_ANALYSIS_COMPLETED);
    }

    @Bean
    public Binding analysisCompletedDlqBinding(Queue analysisCompletedDlq, DirectExchange olivesmartDeadLetterExchange) {
        return BindingBuilder.bind(analysisCompletedDlq).to(olivesmartDeadLetterExchange).with(queueAnalysisCompleted + ".dlq");
    }

    @Bean
    public Binding analysisFailedBinding(Queue analysisFailedQueue, TopicExchange olivesmartEventsExchange) {
        return BindingBuilder.bind(analysisFailedQueue).to(olivesmartEventsExchange).with(RK_ANALYSIS_FAILED);
    }

    @Bean
    public Binding analysisFailedDlqBinding(Queue analysisFailedDlq, DirectExchange olivesmartDeadLetterExchange) {
        return BindingBuilder.bind(analysisFailedDlq).to(olivesmartDeadLetterExchange).with(queueAnalysisFailed + ".dlq");
    }
}
