package com.olivesmart.alert.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "olivesmart.alert")
public record AlertProperties(
        String authBaseUrl,
        String authIssuer,
        String jwkSetUri,
        String userAudience,
        String clientId,
        String clientSecret,
        String analysisBaseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        int httpMaxRetries,
        int priorityPageSize,
        int maxDeliveryRetries,
        List<String> corsAllowedOrigins
) {}
