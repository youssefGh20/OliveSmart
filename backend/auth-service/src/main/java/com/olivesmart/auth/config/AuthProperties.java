package com.olivesmart.auth.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;
import java.util.List;

@ConfigurationProperties(prefix = "olivesmart.auth")
public record AuthProperties(
        String issuer,
        String userAudience,
        String internalAudience,
        Duration accessTokenTtl,
        Duration refreshTokenTtl,
        Duration serviceTokenTtl,
        Keystore keystore,
        Bootstrap bootstrap,
        Cors cors,
        Clients clients,
        ObservationService observationService
) {
    public record Keystore(
            String path,
            String password,
            String alias,
            String keyPassword
    ) {}

    public record Bootstrap(
            boolean enabled,
            String adminEmail,
            String adminPassword
    ) {}

    public record Cors(
            List<String> allowedOrigins
    ) {}

    public record Clients(
            DevPublic devPublic,
            Bff bff,
            ServiceClient observationService,
            ServiceClient authInternal,
            ServiceClient analysisService,
            ServiceClient mlService,
            ServiceClient alertService
    ) {
        public record DevPublic(
                String clientId,
                List<String> redirectUris,
                List<String> postLogoutRedirectUris
        ) {}

        public record Bff(
                String clientId,
                String clientSecret,
                List<String> redirectUris,
                List<String> postLogoutRedirectUris
        ) {}

        public record ServiceClient(
                String clientId,
                String clientSecret
        ) {}
    }

    public record ObservationService(
            String baseUrl,
            Duration connectTimeout,
            Duration readTimeout
    ) {}
}
