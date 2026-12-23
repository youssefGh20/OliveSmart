package com.olivesmart.analysis.client;

import com.olivesmart.analysis.config.AnalysisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.Collection;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class HttpAuthAccessClient implements AuthAccessClient {

    private static final Logger log = LoggerFactory.getLogger(HttpAuthAccessClient.class);

    private final ServiceTokenProvider tokenProvider;
    private final RestClient restClient;

    public HttpAuthAccessClient(AnalysisProperties properties, ServiceTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout() != null ? properties.connectTimeout() : Duration.ofSeconds(3));
        factory.setReadTimeout(properties.readTimeout() != null ? properties.readTimeout() : Duration.ofSeconds(5));
        String baseUrl = (properties.authBaseUrl() == null || properties.authBaseUrl().isBlank())
                ? "http://127.0.0.1:8083" : properties.authBaseUrl();
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public AccessDecision checkAccess(UUID userId, UUID areaId) {
        String token = tokenProvider.getToken("access:read");
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> body = restClient.get()
                    .uri(u -> u.path("/internal/access")
                            .queryParam("userId", userId)
                            .queryParam("areaId", areaId)
                            .build())
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(Map.class);
            if (body == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Empty response from authorization service");
            }
            boolean allowed = Boolean.TRUE.equals(body.get("allowed"));
            Set<String> roles = new HashSet<>();
            if (body.get("roles") instanceof Collection<?> list) {
                list.forEach(item -> { if (item != null) roles.add(item.toString()); });
            }
            return new AccessDecision(allowed, roles);
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().value() == 401) tokenProvider.evict("access:read");
            log.warn("Auth Service rejected /internal/access with HTTP {}", ex.getStatusCode().value());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Authorization service rejected access verification");
        } catch (Exception ex) {
            log.warn("Auth Service unavailable during access check: {}", ex.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Authorization service is temporarily unavailable");
        }
    }
}
