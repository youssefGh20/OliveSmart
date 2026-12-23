package com.olivesmart.discovery.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "olivesmart.eureka.security")
public record DiscoverySecurityProperties(
        String username,
        String password
) {
}
