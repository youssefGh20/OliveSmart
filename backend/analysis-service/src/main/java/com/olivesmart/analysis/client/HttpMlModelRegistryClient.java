package com.olivesmart.analysis.client;

import com.olivesmart.analysis.config.AnalysisProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.List;

/**
 * Calls the future Python ML Service GET /internal/models with scope model:read.
 * Fails closed with 503 Service Unavailable until the real ML Service is deployed.
 */
@Component
public class HttpMlModelRegistryClient implements MlModelRegistryClient {

    private static final Logger log = LoggerFactory.getLogger(HttpMlModelRegistryClient.class);

    private final ServiceTokenProvider tokenProvider;
    private final RestClient restClient;

    public HttpMlModelRegistryClient(AnalysisProperties properties, ServiceTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout() != null ? properties.connectTimeout() : Duration.ofSeconds(3));
        factory.setReadTimeout(properties.readTimeout() != null ? properties.readTimeout() : Duration.ofSeconds(5));
        String baseUrl = (properties.mlBaseUrl() == null || properties.mlBaseUrl().isBlank())
                ? "http://127.0.0.1:8085" : properties.mlBaseUrl();
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public List<ModelManifest> listModels() {
        String token = tokenProvider.getToken("model:read");
        try {
            List<ModelManifest> models = restClient.get()
                    .uri("/internal/models")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(new ParameterizedTypeReference<List<ModelManifest>>() {});
            return models == null ? List.of() : models;
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().value() == 401) tokenProvider.evict("model:read");
            log.warn("ML Service rejected /internal/models with HTTP {}", ex.getStatusCode().value());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "ML Service model registry is unavailable");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("ML Service unavailable at /internal/models: {}", ex.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "ML Service is currently unavailable; model metadata cannot be verified");
        }
    }
}
