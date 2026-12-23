package com.olivesmart.auth.config;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClient;
import org.springframework.security.oauth2.server.authorization.client.RegisteredClientRepository;
import org.springframework.security.oauth2.server.authorization.settings.ClientSettings;
import org.springframework.security.oauth2.server.authorization.settings.TokenSettings;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Idempotently persists the three OAuth2 client categories into JDBC RegisteredClientRepository
 * (dev public PKCE client, confidential BFF client with refresh token rotation, and least-privilege
 * internal service clients). Secrets come exclusively from external environment variables.
 */
@Component
@Order(1)
public class RegisteredClientInitializer implements ApplicationRunner {

    private final RegisteredClientRepository clientRepository;
    private final PasswordEncoder passwordEncoder;
    private final AuthProperties properties;

    public RegisteredClientInitializer(
            RegisteredClientRepository clientRepository,
            PasswordEncoder passwordEncoder,
            AuthProperties properties
    ) {
        this.clientRepository = clientRepository;
        this.passwordEncoder = passwordEncoder;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        registerDevPublicClient();
        registerBffConfidentialClient();
        registerInternalServiceClient(
                properties.clients().observationService(),
                "Observation Service Internal Client",
                List.of("access:read")
        );
        registerInternalServiceClient(
                properties.clients().authInternal(),
                "Auth Service Internal Area Verification Client",
                List.of("area:read")
        );
        registerInternalServiceClient(
                properties.clients().analysisService(),
                "Analysis Service Internal Client",
                List.of("access:read", "dataset:read", "model:read")
        );
        registerInternalServiceClient(
                properties.clients().mlService(),
                "ML Service Internal Client",
                List.of("dataset:read", "run:execute")
        );
        registerInternalServiceClient(
                properties.clients().alertService(),
                "Alert Service Internal Client",
                List.of("result:read", "access:read")
        );
    }

    private void registerDevPublicClient() {
        AuthProperties.Clients.DevPublic cfg = properties.clients().devPublic();
        validateRedirectUris(cfg.redirectUris(), cfg.clientId());

        RegisteredClient existing = clientRepository.findByClientId(cfg.clientId());
        String id = existing != null ? existing.getId() : UUID.randomUUID().toString();
        Instant issuedAt = existing != null && existing.getClientIdIssuedAt() != null
                ? existing.getClientIdIssuedAt() : Instant.now();

        RegisteredClient.Builder builder = RegisteredClient.withId(id)
                .clientId(cfg.clientId())
                .clientIdIssuedAt(issuedAt)
                .clientName("OliveSmart Development Public Client (PKCE)")
                .clientAuthenticationMethod(ClientAuthenticationMethod.NONE)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .scope(OidcScopes.OPENID)
                .scope(OidcScopes.PROFILE)
                .scope(OidcScopes.EMAIL)
                .scope("olivesmart.read")
                .scope("olivesmart.write")
                .clientSettings(ClientSettings.builder()
                        .requireProofKey(true)
                        .requireAuthorizationConsent(false)
                        .build())
                .tokenSettings(TokenSettings.builder()
                        .accessTokenTimeToLive(properties.accessTokenTtl())
                        .build());

        cfg.redirectUris().forEach(builder::redirectUri);
        if (cfg.postLogoutRedirectUris() != null) {
            cfg.postLogoutRedirectUris().stream()
                    .filter(u -> u != null && !u.isBlank())
                    .forEach(builder::postLogoutRedirectUri);
        }
        clientRepository.save(builder.build());
    }

    private void registerBffConfidentialClient() {
        AuthProperties.Clients.Bff cfg = properties.clients().bff();
        validateRedirectUris(cfg.redirectUris(), cfg.clientId());
        requireNonBlankSecret(cfg.clientSecret(), cfg.clientId());

        RegisteredClient existing = clientRepository.findByClientId(cfg.clientId());
        String id = existing != null ? existing.getId() : UUID.randomUUID().toString();
        Instant issuedAt = existing != null && existing.getClientIdIssuedAt() != null
                ? existing.getClientIdIssuedAt() : Instant.now();
        String encodedSecret = resolveEncodedSecret(existing, cfg.clientSecret());

        RegisteredClient.Builder builder = RegisteredClient.withId(id)
                .clientId(cfg.clientId())
                .clientIdIssuedAt(issuedAt)
                .clientSecret(encodedSecret)
                .clientName("OliveSmart BFF / Gateway Confidential Client")
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .authorizationGrantType(AuthorizationGrantType.REFRESH_TOKEN)
                .scope(OidcScopes.OPENID)
                .scope(OidcScopes.PROFILE)
                .scope(OidcScopes.EMAIL)
                .scope("olivesmart.read")
                .scope("olivesmart.write")
                .clientSettings(ClientSettings.builder()
                        .requireProofKey(true)
                        .requireAuthorizationConsent(false)
                        .build())
                .tokenSettings(TokenSettings.builder()
                        .accessTokenTimeToLive(properties.accessTokenTtl())
                        .refreshTokenTimeToLive(properties.refreshTokenTtl())
                        .reuseRefreshTokens(false) // Refresh token rotation enabled
                        .build());

        cfg.redirectUris().forEach(builder::redirectUri);
        if (cfg.postLogoutRedirectUris() != null) {
            cfg.postLogoutRedirectUris().forEach(builder::postLogoutRedirectUri);
        }
        clientRepository.save(builder.build());
    }

    private void registerInternalServiceClient(
            AuthProperties.Clients.ServiceClient cfg,
            String clientName,
            List<String> scopes
    ) {
        requireNonBlankSecret(cfg.clientSecret(), cfg.clientId());

        RegisteredClient existing = clientRepository.findByClientId(cfg.clientId());
        String id = existing != null ? existing.getId() : UUID.randomUUID().toString();
        Instant issuedAt = existing != null && existing.getClientIdIssuedAt() != null
                ? existing.getClientIdIssuedAt() : Instant.now();
        String encodedSecret = resolveEncodedSecret(existing, cfg.clientSecret());

        RegisteredClient.Builder builder = RegisteredClient.withId(id)
                .clientId(cfg.clientId())
                .clientIdIssuedAt(issuedAt)
                .clientSecret(encodedSecret)
                .clientName(clientName)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_POST)
                .authorizationGrantType(AuthorizationGrantType.CLIENT_CREDENTIALS)
                .clientSettings(ClientSettings.builder()
                        .requireProofKey(false)
                        .requireAuthorizationConsent(false)
                        .build())
                .tokenSettings(TokenSettings.builder()
                        .accessTokenTimeToLive(properties.serviceTokenTtl())
                        .build());

        scopes.forEach(builder::scope);
        clientRepository.save(builder.build());
    }

    private String resolveEncodedSecret(RegisteredClient existing, String rawSecret) {
        if (existing != null && existing.getClientSecret() != null
                && passwordEncoder.matches(rawSecret, existing.getClientSecret())) {
            return existing.getClientSecret();
        }
        return passwordEncoder.encode(rawSecret);
    }

    private static void validateRedirectUris(List<String> uris, String clientId) {
        if (uris == null || uris.isEmpty()) {
            throw new IllegalStateException("Client '" + clientId + "' must register at least one redirect URI");
        }
        for (String uri : uris) {
            if (uri == null || uri.isBlank() || uri.contains("*")) {
                throw new IllegalStateException(
                        "Wildcard or blank redirect URI is forbidden for OAuth2 client '" + clientId + "'");
            }
        }
    }

    private static void requireNonBlankSecret(String secret, String clientId) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("Missing client secret for confidential OAuth2 client '" + clientId + "'");
        }
    }
}
