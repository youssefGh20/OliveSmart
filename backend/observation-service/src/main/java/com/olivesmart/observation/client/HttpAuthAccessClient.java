package com.olivesmart.observation.client;

import com.olivesmart.observation.config.ObservationAuthProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * HTTP client for Auth Service internal study-area authorization checks.
 * Uses bounded connect/read timeouts and fails closed with HTTP 503 if Auth Service is unavailable.
 */
@Component
public class HttpAuthAccessClient implements AuthAccessClient {

    private static final Logger log = LoggerFactory.getLogger(HttpAuthAccessClient.class);
    private static final Duration EXPIRY_SKEW = Duration.ofSeconds(30);

    private final ObservationAuthProperties properties;
    private final RestClient authRestClient;

    private volatile CachedToken cachedToken;

    private record CachedToken(String accessToken, Instant expiresAt) {
        boolean isUsable() {
            return accessToken != null && Instant.now().plus(EXPIRY_SKEW).isBefore(expiresAt);
        }
    }

    public HttpAuthAccessClient(ObservationAuthProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        Duration connectTimeout = properties.connectTimeout() != null
                ? properties.connectTimeout() : Duration.ofSeconds(3);
        Duration readTimeout = properties.readTimeout() != null
                ? properties.readTimeout() : Duration.ofSeconds(5);
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);

        String baseUrl = (properties.baseUrl() == null || properties.baseUrl().isBlank())
                ? "http://127.0.0.1:8083"
                : properties.baseUrl();
        this.authRestClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(factory)
                .build();
    }

    @Override
    public AccessDecision checkAccess(UUID userId, UUID areaId) {
        String token = obtainAccessReadToken();
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = authRestClient.get()
                    .uri(uriBuilder -> uriBuilder
                            .path("/internal/access")
                            .queryParam("userId", userId)
                            .queryParam("areaId", areaId)
                            .build())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(Map.class);

            if (body == null) {
                throw unavailable("Empty response from authorization service");
            }
            boolean allowed = Boolean.TRUE.equals(body.get("allowed"));
            Set<String> roles = new HashSet<>();
            Object rawRoles = body.get("roles");
            if (rawRoles instanceof Collection<?> list) {
                for (Object item : list) {
                    if (item != null) {
                        roles.add(item.toString());
                    }
                }
            }
            return new AccessDecision(allowed, roles);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().value() == 401) {
                cachedToken = null;
            }
            log.warn("Auth Service rejected /internal/access check with HTTP {}", ex.getStatusCode().value());
            throw unavailable("Authorization service rejected access verification");
        } catch (Exception ex) {
            log.warn("Auth Service unavailable during access verification: {}", ex.getClass().getSimpleName());
            throw unavailable("Authorization service is temporarily unavailable");
        }
    }

    private String obtainAccessReadToken() {
        CachedToken existing = this.cachedToken;
        if (existing != null && existing.isUsable()) {
            return existing.accessToken();
        }
        synchronized (this) {
            if (this.cachedToken != null && this.cachedToken.isUsable()) {
                return this.cachedToken.accessToken();
            }
            String clientId = properties.clientId();
            String clientSecret = properties.clientSecret();
            if (clientId == null || clientId.isBlank() || clientSecret == null || clientSecret.isBlank()) {
                log.error("Missing observation-service OAuth2 client credentials for Auth Service access checks");
                throw unavailable("Authorization service client is not configured");
            }

            String basic = Base64.getEncoder().encodeToString(
                    (clientId + ":" + clientSecret).getBytes(StandardCharsets.UTF_8));
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "client_credentials");
            form.add("scope", "access:read");

            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> response = authRestClient.post()
                        .uri("/oauth2/token")
                        .header(HttpHeaders.AUTHORIZATION, "Basic " + basic)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form)
                        .retrieve()
                        .body(Map.class);

                if (response == null || !(response.get("access_token") instanceof String token)) {
                    throw new IllegalStateException("Token endpoint returned no access_token");
                }
                long expiresIn = response.get("expires_in") instanceof Number n ? n.longValue() : 300L;
                this.cachedToken = new CachedToken(token, Instant.now().plusSeconds(expiresIn));
                return token;
            } catch (Exception ex) {
                log.warn("Failed to acquire access:read token from Auth Service: {}", ex.getClass().getSimpleName());
                throw unavailable("Authorization service is temporarily unavailable");
            }
        }
    }

    private static ResponseStatusException unavailable(String message) {
        return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, message);
    }
}
