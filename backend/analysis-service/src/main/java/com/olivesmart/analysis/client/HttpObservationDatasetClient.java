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
import java.util.UUID;

@Component
public class HttpObservationDatasetClient implements ObservationDatasetClient {

    private static final Logger log = LoggerFactory.getLogger(HttpObservationDatasetClient.class);

    private final ServiceTokenProvider tokenProvider;
    private final RestClient restClient;

    public HttpObservationDatasetClient(AnalysisProperties properties, ServiceTokenProvider tokenProvider) {
        this.tokenProvider = tokenProvider;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(properties.connectTimeout() != null ? properties.connectTimeout() : Duration.ofSeconds(3));
        factory.setReadTimeout(properties.readTimeout() != null ? properties.readTimeout() : Duration.ofSeconds(5));
        String baseUrl = (properties.observationBaseUrl() == null || properties.observationBaseUrl().isBlank())
                ? "http://127.0.0.1:8082" : properties.observationBaseUrl();
        this.restClient = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public DatasetMetadata getDataset(UUID datasetId) {
        String token = tokenProvider.getToken("dataset:read");
        try {
            DatasetMetadata body = restClient.get()
                    .uri("/internal/datasets/{id}", datasetId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .retrieve()
                    .body(DatasetMetadata.class);
            if (body == null) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                        "Empty dataset response from Observation Service");
            }
            return body;
        } catch (HttpClientErrorException.NotFound ex) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset version not found");
        } catch (HttpClientErrorException.Conflict ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dataset version is not READY");
        } catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().value() == 401) tokenProvider.evict("dataset:read");
            log.warn("Observation Service rejected /internal/datasets/{} with HTTP {}",
                    datasetId, ex.getStatusCode().value());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Unable to verify dataset metadata with Observation Service");
        } catch (ResponseStatusException ex) {
            throw ex;
        } catch (Exception ex) {
            log.warn("Observation Service unavailable while reading dataset {}: {}",
                    datasetId, ex.getClass().getSimpleName());
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Observation Service is temporarily unavailable");
        }
    }
}
