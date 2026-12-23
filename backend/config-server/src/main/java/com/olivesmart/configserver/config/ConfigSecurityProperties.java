package com.olivesmart.configserver.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

@ConfigurationProperties(prefix = "olivesmart.config.security")
public record ConfigSecurityProperties(
        String adminUsername,
        String adminPassword,
        Map<String, String> clients
) {
}
