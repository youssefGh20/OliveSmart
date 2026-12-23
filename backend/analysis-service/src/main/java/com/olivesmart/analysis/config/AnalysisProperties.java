package com.olivesmart.analysis.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "olivesmart.analysis")
public record AnalysisProperties(
        String authBaseUrl,
        String authIssuer,
        String jwkSetUri,
        String userAudience,
        String internalAudience,
        String clientId,
        String clientSecret,
        String observationBaseUrl,
        String mlBaseUrl,
        Duration connectTimeout,
        Duration readTimeout,
        int defaultLeaseSeconds,
        int maxLeaseSeconds,
        int defaultMaxAttempts,
        List<String> corsAllowedOrigins
) {}
