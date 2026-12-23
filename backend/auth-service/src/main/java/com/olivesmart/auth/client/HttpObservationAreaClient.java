package com.olivesmart.auth.client;

import com.olivesmart.auth.config.AuthProperties;
import com.olivesmart.auth.exception.AuthApiException;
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

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.UUID;

/**
 * Calls Observation Service GET /internal/areas/{areaId} using a least-privilege OAuth2
 * client_credentials bearer token with scope area:read.
 * Never grants access silently when Observation Service is unreachable or rejects verification.
 */
@Component
public class HttpObservationAreaClient implements ObservationAreaClient {

    private static final Logger log = LoggerFactory.getLogger(HttpObservationAreaClient.class);
    private static final Duration EXPIRY_SKEW = Duration.ofSeconds(30);

    private final AuthProperties properties;
    private final RestClient observationRestClient;
    private final RestClient tokenRestClient;

    private volatile CachedToken cachedToken;

    private record CachedToken(String accessToken, Instant expiresAt) {
        boolean isUsable() {
            return accessToken != null && Instant.now().plus(EXPIRY_SKEW).isBefore(expiresAt);
        }
    }

    public HttpObservationAreaClient(AuthProperties properties) {
        this.properties = properties;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        Duration connectTimeout = properties.observationService().connectTimeout() != null
                ? properties.observationService().connectTimeout() : Duration.ofSeconds(3);
        Duration readTimeout = properties.observationService().readTimeout() != null
                ? properties.observationService().readTimeout() : Duration.ofSeconds(5);
        factory.setConnectTimeout(connectTimeout);
        factory.setReadTimeout(readTimeout);

        this.observationRestClient = RestClient.builder()
                .baseUrl(properties.observationService().baseUrl())
                .requestFactory(factory)
                .build();
        this.tokenRestClient = RestClient.builder()
                .baseUrl(properties.issuer())
                .requestFactory(factory)
                .build();
    }

    @Override
    public void assertAreaExists(UUID areaId) {
        String bearerToken = obtainAreaReadToken();
        try {
            observationRestClient.get()
                    .uri("/internal/areas/{areaId}", areaId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + bearerToken)
                    .retrieve()
                    .toBodilessEntity();
        } catch (HttpClientErrorException.NotFound ex) {
            throw new AuthApiException(HttpStatus.NOT_FOUND, "Study area not found");
        } catch (HttpClientErrorException ex) {
            log.warn("Observation Service rejected area verification for {} with status {}",
                    areaId, ex.getStatusCode().value());
            if (ex.getStatusCode().value() == 401) {
                cachedToken = null;
            }
            throw new AuthApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to verify study area with Observation Service"
            );
        } catch (Exception ex) {
            log.warn("Observation Service unavailable while verifying study area {}: {}",
                    areaId, ex.getClass().getSimpleName());
            throw new AuthApiException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Observation Service is unavailable; cannot verify study area"
            );
        }
    }

    private String obtainAreaReadToken() {
        CachedToken existing = this.cachedToken;
        if (existing != null && existing.isUsable()) {
            return existing.accessToken();
        }
        synchronized (this) {
            if (this.cachedToken != null && this.cachedToken.isUsable()) {
                return this.cachedToken.accessToken();
            }
            AuthProperties.Clients.ServiceClient client = properties.clients().authInternal();
            String basic = Base64.getEncoder().encodeToString(
                    (client.clientId() + ":" + client.clientSecret()).getBytes(StandardCharsets.UTF_8)
            );
            MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
            form.add("grant_type", "client_credentials");
            form.add("scope", "area:read");

            try {
                @SuppressWarnings("unchecked")
                Map<String, Object> response = tokenRestClient.post()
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
                log.warn("Failed to obtain internal area:read service token: {}", ex.getClass().getSimpleName());
                throw new AuthApiException(
                        HttpStatus.SERVICE_UNAVAILABLE,
                        "Unable to acquire internal authorization token for study area verification"
                );
            }
        }
    }
}
