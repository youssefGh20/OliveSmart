package com.olivesmart.gateway.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;

@ConfigurationProperties(prefix = "olivesmart.gateway")
public record GatewayProperties(
        String authIssuer,
        String jwkSetUri,
        String userAudience,
        List<String> corsAllowedOrigins,
        RateLimit rateLimit,
        Metrics metrics
) {
    public record RateLimit(
            boolean enabled,
            double requestsPerSecond,
            int burstCapacity
    ) {
    }

    public record Metrics(
            String username,
            String password
    ) {
    }
}
