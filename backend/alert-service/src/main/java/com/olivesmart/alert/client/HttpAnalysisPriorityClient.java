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
import java.util.UUID;

/**
 * Calls Analysis Service GET /internal/analyses/{runId}/priorities?priority=SUSTAINED_PRIORITY
 * using alert-service-client with scope result:read, bounded timeouts, and bounded retries.
 */
@Component
public class HttpAnalysisPriorityClient implements AnalysisPriorityClient {

    private static final Logger log = LoggerFactory.getLogger(HttpAnalysisPriorityClient.class);
    private static final String SCOPE_RESULT_READ = "result:read";
    private static final String PRIORITY_FILTER = "SUSTAINED_PRIORITY";

    private final ServiceTokenProvider tokenProvider;
    private final RestClient restClient;
    private final int maxRetries;

    public HttpAnalysisPriorityClient(AlertProperties properties, ServiceTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
        this.maxRetries = Math.max(1, properties.httpMaxRetries());
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout() != null ? properties.connectTimeout() : Duration.ofSeconds(3));
        factory.setReadTimeout(properties.readTimeout() != null ? properties.readTimeout() : Duration.ofSeconds(15));
        String baseUrl = (properties.analysisBaseUrl() == null || properties.analysisBaseUrl().isBlank())
                ? "http://127.0.0.1:8084" : properties.analysisBaseUrl();
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public PriorityPage fetchPriorities(UUID runId, String cursor, int limit) {
        Exception lastEx = null;
        for (int attempt = 1; attempt <= maxRetries; attempt++) {
            String token = tokenProvider.getToken(SCOPE_RESULT_READ);
            try {
                PriorityPage page = restClient.get()
                        .uri(uriBuilder -> {
                            var b = uriBuilder.path("/internal/analyses/{runId}/priorities")
                                    .queryParam("priority", PRIORITY_FILTER)
                                    .queryParam("limit", limit);
                            if (cursor != null && !cursor.isBlank()) {
                                b.queryParam("cursor", cursor);
                            }
                            return b.build(runId);
                        })
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .retrieve()
                        .body(PriorityPage.class);
                if (page == null) {
                    throw new IllegalStateException("Empty response from Analysis Service priorities endpoint");
                }
                return page;
            } catch (HttpClientErrorException.Unauthorized ex) {
                tokenProvider.evict(SCOPE_RESULT_READ);
                lastEx = ex;
                if (attempt == maxRetries) break;
            } catch (HttpClientErrorException.Conflict | HttpClientErrorException.NotFound ex) {
                throw new NonCompletedAnalysisException(
                        "Analysis run " + runId + " is not COMPLETED or does not exist (HTTP "
                                + ex.getStatusCode().value() + ")");
            } catch (HttpClientErrorException ex) {
                throw new ResponseStatusException(HttpStatus.BAD_GATEWAY,
                        "Analysis Service rejected priorities request with HTTP " + ex.getStatusCode().value());
            } catch (Exception ex) {
                lastEx = ex;
                log.warn("Transient failure fetching priorities for run={} cursor={} (attempt {}/{}): {}",
                        runId, cursor, attempt, maxRetries, ex.getClass().getSimpleName());
                if (attempt < maxRetries) {
                    try { Thread.sleep(300L * attempt); } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }
        throw new ResponseStatusException(
                HttpStatus.SERVICE_UNAVAILABLE,
                "Analysis Service unavailable while fetching priorities for run " + runId,
                lastEx);
    }
}
