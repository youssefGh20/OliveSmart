package com.olivesmart.observation.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "olivesmart.auth")
public record ObservationAuthProperties(
        String baseUrl,
        String issuer,
        String jwkSetUri,
        String userAudience,
        String internalAudience,
        String clientId,
        String clientSecret,
        Duration connectTimeout,
        Duration readTimeout,
        List<String> corsAllowedOrigins
) {}
