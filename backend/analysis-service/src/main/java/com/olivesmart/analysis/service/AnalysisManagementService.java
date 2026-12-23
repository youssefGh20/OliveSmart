package com.olivesmart.analysis.service;

import com.olivesmart.analysis.client.ObservationDatasetClient;
import com.olivesmart.analysis.config.AnalysisProperties;
import com.olivesmart.analysis.dto.AnalysisRunResponse;
import com.olivesmart.analysis.dto.CreateAnalysisRequest;
import com.olivesmart.analysis.entity.AnalysisRunEntity;
import com.olivesmart.analysis.entity.ModelManifestMetadataEntity;
import com.olivesmart.analysis.entity.OutboxEventEntity;
import com.olivesmart.analysis.mapper.AnalysisMapper;
import com.olivesmart.analysis.messaging.RabbitConfig;
import com.olivesmart.analysis.repository.AnalysisRunRepository;
import com.olivesmart.analysis.repository.OutboxEventRepository;
import com.olivesmart.analysis.security.AreaAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class AnalysisManagementService {

    private final AnalysisRunRepository runRepository;
    private final OutboxEventRepository outboxRepository;
    private final AreaAccessService areaAccessService;
    private final ObservationDatasetClient observationClient;
    private final ModelCatalogService modelCatalogService;
    private final AnalysisMapper mapper;
    private final AnalysisProperties properties;
    private final ObjectMapper objectMapper;

    public AnalysisManagementService(
            AnalysisRunRepository runRepository,
            OutboxEventRepository outboxRepository,
            AreaAccessService areaAccessService,
            ObservationDatasetClient observationClient,
            ModelCatalogService modelCatalogService,
            AnalysisMapper mapper,
            AnalysisProperties properties,
            ObjectMapper objectMapper
    ) {
        this.runRepository = runRepository;
        this.outboxRepository = outboxRepository;
        this.areaAccessService = areaAccessService;
        this.observationClient = observationClient;
        this.modelCatalogService = modelCatalogService;
        this.mapper = mapper;
        this.properties = properties;
        this.objectMapper = objectMapper;
    }

    @Transactional
    public AnalysisRunResponse createAnalysis(
            CreateAnalysisRequest request,
            String idempotencyKey,
            Authentication authentication
    ) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > 128) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Idempotency-Key header is required and must be at most 128 characters");
        }
        String normalizedKey = idempotencyKey.trim();

        // 1. Validate requested period using non-ISO 52-week calendar
        validatePeriodRange(request.fromYear(), request.fromWeek(), request.toYear(), request.toWeek());

        // 2. Enforce AGRONOME + study-area grant via Auth Service /internal/access
        UUID userId = areaAccessService.extractUserId(authentication);
        areaAccessService.requireAreaAnalyze(authentication, request.areaId());

        // 3. Idempotency check (scoped to requesting user + Idempotency-Key)
        String requestHash = computeRequestHash(request);
        Optional<AnalysisRunEntity> existing = runRepository.findByRequestedByAndIdempotencyKey(userId, normalizedKey);
        if (existing.isPresent()) {
            AnalysisRunEntity run = existing.get();
            if (!run.getRequestHash().equals(requestHash)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Idempotency-Key was already used with a different request payload");
            }
            String checksum = modelCatalogService.getPinnedManifest(run.getModelManifestId()).getManifestChecksum();
            return mapper.toRunResponse(run, checksum);
        }

        // 4. Verify dataset via Observation Service internal API
        ObservationDatasetClient.DatasetMetadata dataset = observationClient.getDataset(request.datasetVersion());
        if (!request.areaId().equals(dataset.areaId())) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Dataset version does not belong to the requested study area");
        }
        if (!"READY".equalsIgnoreCase(dataset.status())) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Dataset version is not READY (current status: " + dataset.status() + ")");
        }
        validateDatasetPeriodCoverage(dataset, request.fromYear(), request.toYear());

        // 5. Verify model compatibility and pin immutable model manifest + checksum
        ModelManifestMetadataEntity manifest = modelCatalogService.resolveAndPinModel(request.modelVersion().trim());
        validateModelDatasetCompatibility(manifest, dataset, request.fromYear());

        // 6. Durably create AnalysisRun (QUEUED) + OutboxEvent (analysis.requested.v1) in one transaction
        UUID runId = UUID.randomUUID();
        AnalysisRunEntity run = new AnalysisRunEntity(
                runId,
                request.areaId(),
                request.datasetVersion(),
                manifest.getModelVersion(),
                manifest.getId(),
                userId,
                request.fromYear(),
                request.fromWeek(),
                request.toYear(),
                request.toWeek(),
                normalizedKey,
                requestHash,
                properties.defaultMaxAttempts()
        );
        runRepository.save(run);

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", runId.toString());
        payload.put("areaId", request.areaId().toString());
        payload.put("datasetVersion", request.datasetVersion().toString());
        payload.put("modelVersion", manifest.getModelVersion());
        payload.put("manifestChecksum", manifest.getManifestChecksum());
        payload.put("fromYear", request.fromYear());
        payload.put("fromWeek", request.fromWeek());
        payload.put("toYear", request.toYear());
        payload.put("toWeek", request.toWeek());
        payload.put("attemptNumber", 1);

        OutboxEventEntity outbox = new OutboxEventEntity(
                RabbitConfig.RK_ANALYSIS_REQUESTED,
                RabbitConfig.RK_ANALYSIS_REQUESTED,
                runId,
                runId.toString(),
                toJson(payload)
        );
        outboxRepository.save(outbox);

        return mapper.toRunResponse(run, manifest.getManifestChecksum());
    }

    private static void validatePeriodRange(int fromYear, int fromWeek, int toYear, int toWeek) {
        if (fromWeek < 1 || fromWeek > 52 || toWeek < 1 || toWeek > 52) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Weeks must be between 1 and 52");
        }
        if ((fromYear * 100 + fromWeek) > (toYear * 100 + toWeek)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Start period (fromYear/fromWeek) must be <= end period (toYear/toWeek)");
        }
    }

    private static void validateDatasetPeriodCoverage(
            ObservationDatasetClient.DatasetMetadata dataset, int fromYear, int toYear
    ) {
        if (fromYear < dataset.fromYear() || toYear > dataset.toYear()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Requested years [" + fromYear + ".." + toYear + "] are outside dataset range ["
                            + dataset.fromYear() + ".." + dataset.toYear() + "]");
        }
        List<Integer> available = dataset.availableYears() != null ? dataset.availableYears() : List.of();
        for (int y = fromYear; y <= toYear; y++) {
            if (!available.contains(y)) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Dataset does not contain observations for year " + y);
            }
        }
    }

    private static void validateModelDatasetCompatibility(
            ModelManifestMetadataEntity manifest,
            ObservationDatasetClient.DatasetMetadata dataset,
            int fromYear
    ) {
        if (manifest.isRequiresWeather()) {
            ObservationDatasetClient.DatasetMetadata.WeatherAvailability w = dataset.weather();
            if (w == null || !w.available() || w.days() <= 0) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Model " + manifest.getModelVersion()
                                + " requires weather data, which is not available in dataset "
                                + dataset.datasetVersion());
            }
        }

        int minHistory = manifest.getMinHistoryYears();
        if (minHistory > 0) {
            List<Integer> available = dataset.availableYears() != null ? dataset.availableYears() : List.of();
            long priorYears = available.stream()
                    .filter(y -> y < fromYear)
                    .distinct()
                    .count();
            if (priorYears < minHistory) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Model " + manifest.getModelVersion() + " requires at least " + minHistory
                                + " historical year(s) prior to " + fromYear + ", found " + priorYears);
            }
        }
    }

    private static String computeRequestHash(CreateAnalysisRequest req) {
        String canonical = req.areaId() + "|" + req.datasetVersion() + "|" + req.modelVersion().trim()
                + "|" + req.fromYear() + "|" + req.fromWeek()
                + "|" + req.toYear() + "|" + req.toWeek();
        return BatchChecksumUtil.sha256Hex(canonical);
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize outbox payload", ex);
        }
    }
}
