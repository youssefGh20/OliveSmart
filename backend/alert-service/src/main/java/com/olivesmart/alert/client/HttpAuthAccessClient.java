package com.olivesmart.alert.client;

import com.olivesmart.alert.config.AlertProperties;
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
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Component
public class HttpAuthAccessClient implements AuthAccessClient {

    private static final Logger log = LoggerFactory.getLogger(HttpAuthAccessClient.class);
    private static final String SCOPE_ACCESS_READ = "access:read";

    private final ServiceTokenProvider tokenProvider;
    private final RestClient restClient;

    public HttpAuthAccessClient(AlertProperties properties, ServiceTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout() != null ? properties.connectTimeout() : Duration.ofSeconds(3));
        factory.setReadTimeout(properties.readTimeout() != null ? properties.readTimeout() : Duration.ofSeconds(15));
        String baseUrl = (properties.authBaseUrl() == null || properties.authBaseUrl().isBlank())
                ? "http://127.0.0.1:8083" : properties.authBaseUrl();
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public AccessDecision checkAccess(UUID userId, UUID areaId) {
        return invoke(userId, areaId, true);
    }

    @SuppressWarnings("unchecked")
    private AccessDecision invoke(UUID userId, UUID areaId, boolean retryOnUnauthorized) {
        String token = tokenProvider.getToken(SCOPE_ACCESS_READ);
        try {
            Map<String, Object> body = restClient.get()
                    .uri("/internal/access?userId={userId}&areaId={areaId}", userId, areaId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(Map.class);
            if (body == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Authorization service returned empty response");
            }
            boolean allowed = Boolean.TRUE.equals(body.get("allowed"));
            Set<String> roles = new LinkedHashSet<>();
            if (body.get("roles") instanceof Collection<?> rawRoles) {
                for (Object r : rawRoles) {
                    if (r != null) {
                        roles.add(r.toString().trim().toUpperCase(Locale.ROOT));
                    }
                }
            }
            return new AccessDecision(allowed, Set.copyOf(roles));
        } catch (HttpClientErrorException.Unauthorized ex) {
            if (retryOnUnauthorized) {
                tokenProvider.evict(SCOPE_ACCESS_READ);
                return invoke(userId, areaId, false);
            }
            log.error("Auth Service rejected Alert Service credentials on /internal/access");
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Authorization service unavailable");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Auth Service unavailable during /internal/access check: {}", ex.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Authorization service unavailable");
        }
    }
}
