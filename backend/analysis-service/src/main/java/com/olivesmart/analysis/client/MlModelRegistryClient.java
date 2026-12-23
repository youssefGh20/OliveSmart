package com.olivesmart.analysis.client;

import java.util.List;

/**
 * Contract for the future Python ML Service GET /internal/models endpoint.
 * Never fabricates models, checksums, scores, or metrics when the ML Service is unavailable.
 */
public interface MlModelRegistryClient {

    record ModelManifest(
            String modelVersion,
            String manifestChecksum,
            String description,
            boolean requiresWeather,
            int minHistoryYears,
            List<String> detectorIds,
            List<String> predictorIds,
            String rawManifestJson
    ) {}

    List<ModelManifest> listModels();
}
