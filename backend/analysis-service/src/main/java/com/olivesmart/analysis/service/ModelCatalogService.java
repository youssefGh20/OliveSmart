package com.olivesmart.analysis.service;

import com.olivesmart.analysis.client.MlModelRegistryClient;
import com.olivesmart.analysis.dto.ModelManifestResponse;
import com.olivesmart.analysis.entity.ModelManifestMetadataEntity;
import com.olivesmart.analysis.mapper.AnalysisMapper;
import com.olivesmart.analysis.repository.ModelManifestMetadataRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class ModelCatalogService {

    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");

    private final MlModelRegistryClient mlClient;
    private final ModelManifestMetadataRepository manifestRepository;
    private final AnalysisMapper mapper;

    public ModelCatalogService(
            MlModelRegistryClient mlClient,
            ModelManifestMetadataRepository manifestRepository,
            AnalysisMapper mapper
    ) {
        this.mlClient = mlClient;
        this.manifestRepository = manifestRepository;
        this.mapper = mapper;
    }

    public List<ModelManifestResponse> listAvailableModels() {
        return mlClient.listModels().stream()
                .map(mapper::toModelResponse)
                .toList();
    }

    @Transactional
    public ModelManifestMetadataEntity resolveAndPinModel(String modelVersion) {
        List<MlModelRegistryClient.ModelManifest> manifests = mlClient.listModels();
        MlModelRegistryClient.ModelManifest selected = manifests.stream()
                .filter(m -> modelVersion.equals(m.modelVersion()))
                .findFirst()
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Unknown or unsupported modelVersion: " + modelVersion));

        validateManifest(selected);
        String checksum = selected.manifestChecksum().toLowerCase();

        return manifestRepository.findByModelVersionAndManifestChecksum(selected.modelVersion(), checksum)
                .orElseGet(() -> {
                    String detectors = String.join(",", selected.detectorIds());
                    String predictors = selected.predictorIds() != null
                            ? String.join(",", selected.predictorIds()) : "";
                    String rawJson = selected.rawManifestJson() != null && !selected.rawManifestJson().isBlank()
                            ? selected.rawManifestJson()
                            : "{}";
                    ModelManifestMetadataEntity entity = new ModelManifestMetadataEntity(
                            UUID.randomUUID(),
                            selected.modelVersion(),
                            checksum,
                            rawJson,
                            selected.requiresWeather(),
                            selected.minHistoryYears(),
                            detectors,
                            predictors
                    );
                    return manifestRepository.saveAndFlush(entity);
                });
    }

    public ModelManifestMetadataEntity getPinnedManifest(UUID manifestId) {
        return manifestRepository.findById(manifestId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.INTERNAL_SERVER_ERROR, "Pinned model manifest not found"));
    }

    public Set<String> parseIdSet(String commaSeparated) {
        if (commaSeparated == null || commaSeparated.isBlank()) {
            return Set.of();
        }
        return Set.of(commaSeparated.split(","));
    }

    private void validateManifest(MlModelRegistryClient.ModelManifest m) {
        if (m.manifestChecksum() == null || !SHA256_PATTERN.matcher(m.manifestChecksum()).matches()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "ML model manifest returned an invalid SHA-256 checksum");
        }
        if (m.detectorIds() == null || m.detectorIds().isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "ML model manifest must declare at least one anomaly detector");
        }
        for (String detectorId : m.detectorIds()) {
            if ("persistence".equalsIgnoreCase(detectorId)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_GATEWAY,
                        "Invalid model manifest: persistence is a predictor and cannot be registered as an anomaly detector");
            }
        }
        if (m.minHistoryYears() < 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_GATEWAY, "ML model manifest minHistoryYears cannot be negative");
        }
    }
}
