package com.olivesmart.alert.client;

import com.olivesmart.alert.config.AlertProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class ServiceTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);

    private final AlertProperties properties;
    private final RestClient restClient;
    private final Map<String, CachedToken> cache = new ConcurrentHashMap<>();

    private record CachedToken(String value, Instant expiresAt) {}

    public ServiceTokenProvider(AlertProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout() != null ? properties.connectTimeout() : Duration.ofSeconds(3));
        factory.setReadTimeout(properties.readTimeout() != null ? properties.readTimeout() : Duration.ofSeconds(15));
        String baseUrl = (properties.authBaseUrl() == null || properties.authBaseUrl().isBlank())
                ? "http://127.0.0.1:8083" : properties.authBaseUrl();
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    public String getToken(String scope) {
        CachedToken cached = cache.get(scope);
        if (cached != null && cached.expiresAt().isAfter(Instant.now().plusSeconds(15))) {
            return cached.value();
        }
        return cache.compute(scope, (k, existing) -> {
            if (existing != null && existing.expiresAt().isAfter(Instant.now().plusSeconds(15))) {
                return existing;
            }
            return fetchToken(scope);
        }).value();
    }

    public void evict(String scope) {
        cache.remove(scope);
    }

    @SuppressWarnings("unchecked")
    private CachedToken fetchToken(String scope) {
        if (properties.clientId() == null || properties.clientId().isBlank()
                || properties.clientSecret() == null || properties.clientSecret().isBlank()) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE, "Alert Service OAuth2 client credentials are not configured");
        }
        String basic = Base64.getEncoder().encodeToString(
                (properties.clientId() + ":" + properties.clientSecret()).getBytes(StandardCharsets.UTF_8));
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "client_credentials");
        form.add("scope", scope);

        int maxAttempts = Math.max(1, properties.httpMaxRetries());
        Exception lastEx = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                Map<String, Object> body = restClient.post()
                        .uri("/oauth2/token")
                        .header(HttpHeaders.AUTHORIZATION, "Basic " + basic)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form)
                        .retrieve()
                        .body(Map.class);
                if (body == null || !(body.get("access_token") instanceof String token) || token.isBlank()) {
                    throw new IllegalStateException("Empty access_token in Auth Service response");
                }
                long expiresIn = body.get("expires_in") instanceof Number n ? n.longValue() : 300L;
                return new CachedToken(token, Instant.now().plusSeconds(expiresIn));
            } catch (Exception ex) {
                lastEx = ex;
                log.warn("Failed to acquire service token for scope '{}' (attempt {}/{}): {}",
                        scope, attempt, maxAttempts, ex.getClass().getSimpleName());
                if (attempt < maxAttempts) {
                    try { Thread.sleep(250L * attempt); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        log.error("Unable to acquire service token for scope '{}' after {} attempts: {}",
                scope, maxAttempts, lastEx != null ? lastEx.getClass().getSimpleName() : "unknown");
        throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Authentication service unavailable");
    }
}
