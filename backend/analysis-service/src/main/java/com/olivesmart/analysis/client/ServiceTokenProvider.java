package com.olivesmart.analysis.client;

import com.olivesmart.analysis.config.AnalysisProperties;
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

/**
 * Acquires and caches least-privilege OAuth2 client_credentials tokens from Auth Service
 * per requested scope (access:read, dataset:read, model:read) for analysis-service-client.
 */
@Component
public class ServiceTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(ServiceTokenProvider.class);
    private static final Duration EXPIRY_SKEW = Duration.ofSeconds(30);

    private final AnalysisProperties properties;
    private final RestClient tokenRestClient;
    private final Map<String, CachedToken> cache = new ConcurrentHashMap<>();

    private record CachedToken(String accessToken, Instant expiresAt) {
        boolean isUsable() {
            return accessToken != null && Instant.now().plus(EXPIRY_SKEW).isBefore(expiresAt);
        }
    }

    public ServiceTokenProvider(AnalysisProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout() != null ? properties.connectTimeout() : Duration.ofSeconds(3));
        factory.setReadTimeout(properties.readTimeout() != null ? properties.readTimeout() : Duration.ofSeconds(5));
        String authBase = (properties.authBaseUrl() == null || properties.authBaseUrl().isBlank())
                ? "http://127.0.0.1:8083" : properties.authBaseUrl();
        this.tokenRestClient = RestClient.builder()
                .baseUrl(authBase)
                .requestFactory(factory)
                .build();
    }

    public String getToken(String scope) {
        CachedToken existing = cache.get(scope);
        if (existing != null && existing.isUsable()) {
            return existing.accessToken();
        }
        synchronized (this) {
            existing = cache.get(scope);
            if (existing != null && existing.isUsable()) {
                return existing.accessToken();
            }
            if (properties.clientId() == null || properties.clientId().isBlank()
                    || properties.clientSecret() == null || properties.clientSecret().isBlank()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Analysis Service OAuth2 client credentials are not configured");
            }
            String basic = Base64.getEncoder().encodeToString(
                    (properties.clientId() + ":" + properties.clientSecret()).getBytes(StandardCharsets.UTF_8));
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "client_credentials");
            form.add("scope", scope);

            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> body = tokenRestClient.post()
                        .uri("/oauth2/token")
                        .header(HttpHeaders.AUTHORIZATION, "Basic " + basic)
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .body(form)
                        .retrieve()
                        .body(Map.class);
                if (body == null || !(body.get("access_token") instanceof String token)) {
                    throw new IllegalStateException("No access_token in Auth Service response");
                }
                long expiresIn = body.get("expires_in") instanceof Number n ? n.longValue() : 300L;
                cache.put(scope, new CachedToken(token, Instant.now().plusSeconds(expiresIn)));
                return token;
            } catch (Exception ex) {
                log.warn("Failed to acquire '{}' service token from Auth Service: {}",
                        scope, ex.getClass().getSimpleName());
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Authorization service is temporarily unavailable");
            }
        }
    }

    public void evict(String scope) {
        cache.remove(scope);
    }
}
