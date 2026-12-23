package com.olivesmart.observation.messaging;

import org.springframework.amqp.core.TopicExchange;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Declares the durable OliveSmart topic exchange used by Observation Service's
 * transactional outbox publisher.
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "olivesmart.messaging.enabled", havingValue = "true", matchIfMissing = true)
public class ObservationMessagingConfig {

    @Bean
    public TopicExchange olivesmartEventsExchange(
            @Value("${olivesmart.messaging.exchange:olivesmart.events}") String exchangeName
    ) {
        return new TopicExchange(exchangeName, true, false);
    }
}
