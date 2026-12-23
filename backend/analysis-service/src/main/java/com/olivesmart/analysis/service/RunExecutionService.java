package com.olivesmart.analysis.service;

import com.olivesmart.analysis.config.AnalysisProperties;
import com.olivesmart.analysis.dto.AnalysisRunResponse;
import com.olivesmart.analysis.dto.ClaimRunRequest;
import com.olivesmart.analysis.dto.ClaimRunResponse;
import com.olivesmart.analysis.dto.CompleteRunRequest;
import com.olivesmart.analysis.dto.DetectorScoreDto;
import com.olivesmart.analysis.dto.FailRunRequest;
import com.olivesmart.analysis.dto.HeartbeatRequest;
import com.olivesmart.analysis.dto.HeartbeatResponse;
import com.olivesmart.analysis.dto.MetricDto;
import com.olivesmart.analysis.dto.PredictorValueDto;
import com.olivesmart.analysis.dto.SubmitBatchRequest;
import com.olivesmart.analysis.dto.SubmitBatchResponse;
import com.olivesmart.analysis.entity.AnalysisRunEntity;
import com.olivesmart.analysis.entity.AnalysisStatus;
import com.olivesmart.analysis.entity.AttemptStatus;
import com.olivesmart.analysis.entity.ModelManifestMetadataEntity;
import com.olivesmart.analysis.entity.OutboxEventEntity;
import com.olivesmart.analysis.entity.RunAttemptEntity;
import com.olivesmart.analysis.mapper.AnalysisMapper;
import com.olivesmart.analysis.messaging.RabbitConfig;
import com.olivesmart.analysis.repository.AnalysisRunRepository;
import com.olivesmart.analysis.repository.OutboxEventRepository;
import com.olivesmart.analysis.repository.RunAttemptRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.ObjectMapper;

import java.sql.PreparedStatement;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Implements the internal worker job execution protocol:
 * exclusive lease claim, heartbeat, checksummed idempotent result batches,
 * completion verification, failure/retry isolation, and transactional outbox events.
 */
@Service
public class RunExecutionService {

    private static final Pattern SHA256_PATTERN = Pattern.compile("^[0-9a-fA-F]{64}$");
    private static final int MIN_LEASE_SECONDS = 1;

    private final AnalysisRunRepository runRepository;
    private final RunAttemptRepository attemptRepository;
    private final OutboxEventRepository outboxRepository;
    private final ModelCatalogService modelCatalogService;
    private final JdbcTemplate jdbcTemplate;
    private final AnalysisMapper mapper;
    private final AnalysisProperties properties;
    private final ObjectMapper objectMapper;
    private final TransactionTemplate transactionTemplate;

    public RunExecutionService(
            AnalysisRunRepository runRepository,
            RunAttemptRepository attemptRepository,
            OutboxEventRepository outboxRepository,
            ModelCatalogService modelCatalogService,
            JdbcTemplate jdbcTemplate,
            AnalysisMapper mapper,
            AnalysisProperties properties,
            ObjectMapper objectMapper,
            PlatformTransactionManager transactionManager
    ) {
        this.runRepository = runRepository;
        this.attemptRepository = attemptRepository;
        this.outboxRepository = outboxRepository;
        this.modelCatalogService = modelCatalogService;
        this.jdbcTemplate = jdbcTemplate;
        this.mapper = mapper;
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.transactionTemplate = new TransactionTemplate(transactionManager);
    }

    /**
     * Claims an exclusive execution lease for a QUEUED run or a RUNNING run whose lease expired.
     * Uses TransactionTemplate so a terminal MAX_ATTEMPTS_EXCEEDED transition commits before returning 409.
     */
    public ClaimRunResponse claim(UUID runId, ClaimRunRequest request) {
        ClaimOutcome outcome = transactionTemplate.execute(status -> doClaim(runId, request));
        if (outcome == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Claim transaction returned null");
        }
        if (outcome.error() != null) {
            throw outcome.error();
        }
        return outcome.response();
    }

    private ClaimOutcome doClaim(UUID runId, ClaimRunRequest request) {
        AnalysisRunEntity run = runRepository.findByIdForUpdate(runId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Analysis run not found"));

        if (run.getStatus() == AnalysisStatus.COMPLETED || run.getStatus() == AnalysisStatus.FAILED) {
            return ClaimOutcome.fail(new ResponseStatusException(
                    HttpStatus.CONFLICT, "Run is already in terminal state: " + run.getStatus()));
        }

        Instant now = Instant.now();
        Optional<RunAttemptEntity> activeOpt = attemptRepository.findByRunIdAndStatus(runId, AttemptStatus.ACTIVE);
        if (activeOpt.isPresent()) {
            RunAttemptEntity active = activeOpt.get();
            if (active.getLeaseExpiresAt().isAfter(now)) {
                return ClaimOutcome.fail(new ResponseStatusException(
                        HttpStatus.CONFLICT, "Run already has an active lease held by another worker"));
            }
            // Expire abandoned lease before creating a new attempt
            active.setStatus(AttemptStatus.EXPIRED);
            active.setErrorCode("LEASE_EXPIRED");
            active.setErrorMessage("Worker lease expired prior to completion");
            active.setFinishedAt(now);
            attemptRepository.saveAndFlush(active);
        }

        int nextAttemptNumber = (int) attemptRepository.countByRunId(runId) + 1;
        if (nextAttemptNumber > run.getMaxAttempts()) {
            run.setStatus(AnalysisStatus.FAILED);
            run.setActiveAttemptId(null);
            run.setErrorCode("MAX_ATTEMPTS_EXCEEDED");
            run.setErrorMessage("Maximum worker execution attempts exhausted (" + run.getMaxAttempts() + ")");
            run.setCompletedAt(now);
            runRepository.saveAndFlush(run);

            enqueueFailedEvent(run, "MAX_ATTEMPTS_EXCEEDED", run.getErrorMessage());
            return ClaimOutcome.fail(new ResponseStatusException(
                    HttpStatus.CONFLICT, "Maximum execution attempts exceeded; run marked FAILED"));
        }

        int leaseSeconds = resolveLeaseSeconds(request.leaseSeconds());
        UUID leaseToken = UUID.randomUUID();
        Instant expiresAt = now.plusSeconds(leaseSeconds);

        RunAttemptEntity attempt = new RunAttemptEntity(
                runId, nextAttemptNumber, request.workerId().trim(), leaseToken, now, expiresAt);
        attemptRepository.saveAndFlush(attempt);

        run.setStatus(AnalysisStatus.RUNNING);
        if (run.getStartedAt() == null) {
            run.setStartedAt(now);
        }
        runRepository.save(run);

        ModelManifestMetadataEntity manifest = modelCatalogService.getPinnedManifest(run.getModelManifestId());
        return ClaimOutcome.ok(new ClaimRunResponse(
                run.getId(),
                attempt.getId(),
                attempt.getAttemptNumber(),
                attempt.getLeaseToken(),
                attempt.getLeaseExpiresAt(),
                run.getAreaId(),
                run.getDatasetVersion(),
                run.getModelVersion(),
                manifest.getManifestChecksum(),
                run.getFromYear(),
                run.getFromWeek(),
                run.getToYear(),
                run.getToWeek()
        ));
    }

    @Transactional
    public HeartbeatResponse heartbeat(UUID runId, HeartbeatRequest request) {
        AnalysisRunEntity run = lockRunOr404(runId);
        Instant now = Instant.now();
        RunAttemptEntity attempt = requireValidActiveLease(run, request.attemptId(), request.leaseToken(), now);

        int leaseSeconds = resolveLeaseSeconds(request.leaseSeconds());
        attempt.setLastHeartbeatAt(now);
        attempt.setLeaseExpiresAt(now.plusSeconds(leaseSeconds));
        attemptRepository.save(attempt);

        if (request.progress() != null) {
            run.setProgress(request.progress().shortValue());
            runRepository.save(run);
        }

        return new HeartbeatResponse(run.getId(), attempt.getId(), attempt.getLeaseExpiresAt(), run.getProgress());
    }

    @Transactional
    public SubmitBatchResponse submitBatch(UUID runId, String batchId, SubmitBatchRequest request) {
        if (batchId == null || batchId.isBlank() || batchId.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "batchId must be between 1 and 128 characters");
        }
        String normalizedBatchId = batchId.trim();
        if (!SHA256_PATTERN.matcher(request.checksum().trim()).matches()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "checksum must be a valid 64-character hex SHA-256");
        }
        String suppliedChecksum = request.checksum().trim().toLowerCase();

        AnalysisRunEntity run = lockRunOr404(runId);
        Instant now = Instant.now();
        RunAttemptEntity attempt = requireValidActiveLease(run, request.attemptId(), request.leaseToken(), now);

        // Verify payload integrity against canonical SHA-256
        String computedChecksum = BatchChecksumUtil.computeBatchChecksum(request.records());
        if (!computedChecksum.equals(suppliedChecksum)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Batch checksum verification failed: supplied checksum does not match batch records");
        }

        // Deduplicate by (attempt_id, batch_id)
        List<String> existingChecksums = jdbcTemplate.queryForList(
                "SELECT checksum FROM result_batch WHERE attempt_id = ? AND batch_id = ?",
                String.class, attempt.getId(), normalizedBatchId);
        if (!existingChecksums.isEmpty()) {
            String storedChecksum = existingChecksums.get(0).trim().toLowerCase();
            if (storedChecksum.equals(suppliedChecksum)) {
                return new SubmitBatchResponse(
                        run.getId(), attempt.getId(), normalizedBatchId, suppliedChecksum,
                        request.records().size(), true);
            }
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Conflicting content submitted for existing batchId: " + normalizedBatchId);
        }

        // Validate every record against run bounds, non-ISO calendar, and pinned manifest
        ModelManifestMetadataEntity manifest = modelCatalogService.getPinnedManifest(run.getModelManifestId());
        Set<String> allowedDetectors = modelCatalogService.parseIdSet(manifest.getDetectorIds());
        Set<String> allowedPredictors = modelCatalogService.parseIdSet(manifest.getPredictorIds());

        List<PreparedPixelWeek> preparedRows = new ArrayList<>(request.records().size());
        for (SubmitBatchRequest.PixelWeekBatchItem item : request.records()) {
            preparedRows.add(validateAndPrepareRecord(run, item, allowedDetectors, allowedPredictors));
        }

        // Persist batch header + JDBC batch insert pixel_week_result, model_score, prediction
        jdbcTemplate.update("""
                INSERT INTO result_batch (id, run_id, attempt_id, batch_id, checksum, record_count)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(), run.getId(), attempt.getId(),
                normalizedBatchId, suppliedChecksum, preparedRows.size());

        insertPixelWeekBatch(run.getId(), attempt.getId(), preparedRows);
        insertDetectorScoresBatch(preparedRows);
        insertPredictionsBatch(preparedRows);

        attempt.setLastHeartbeatAt(now);
        attemptRepository.save(attempt);
        if (request.progress() != null) {
            run.setProgress(request.progress().shortValue());
            runRepository.save(run);
        }

        return new SubmitBatchResponse(
                run.getId(), attempt.getId(), normalizedBatchId, suppliedChecksum,
                preparedRows.size(), false);
    }

    @Transactional
    public AnalysisRunResponse complete(UUID runId, CompleteRunRequest request) {
        AnalysisRunEntity run = lockRunOr404(runId);
        Instant now = Instant.now();
        RunAttemptEntity attempt = requireValidActiveLease(run, request.attemptId(), request.leaseToken(), now);

        Long actualBatches = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM result_batch WHERE run_id = ? AND attempt_id = ?",
                Long.class, run.getId(), attempt.getId());
        Long actualRecords = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pixel_week_result WHERE run_id = ? AND attempt_id = ?",
                Long.class, run.getId(), attempt.getId());
        Long actualPriorities = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM pixel_week_result WHERE run_id = ? AND attempt_id = ? "
                        + "AND evaluable = TRUE AND priority = 'SUSTAINED_PRIORITY'",
                Long.class, run.getId(), attempt.getId());

        long batchCount = actualBatches != null ? actualBatches : 0L;
        long recordCount = actualRecords != null ? actualRecords : 0L;
        long priorityCount = actualPriorities != null ? actualPriorities : 0L;

        if (batchCount != request.expectedBatchCount() || recordCount != request.expectedRecordCount()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Completion count verification failed: expected "
                            + request.expectedBatchCount() + " batches / " + request.expectedRecordCount()
                            + " records, found " + batchCount + " batches / " + recordCount + " records");
        }

        if (request.metrics() != null && !request.metrics().isEmpty()) {
            insertMetricsBatch(run.getId(), attempt.getId(), request.metrics());
        }

        attempt.setStatus(AttemptStatus.COMPLETED);
        attempt.setFinishedAt(now);
        attemptRepository.save(attempt);

        // Atomically publish winning attempt as the only visible result set
        run.setActiveAttemptId(attempt.getId());
        run.setStatus(AnalysisStatus.COMPLETED);
        run.setProgress((short) 100);
        run.setErrorCode(null);
        run.setErrorMessage(null);
        run.setCompletedAt(now);
        runRepository.save(run);

        ModelManifestMetadataEntity manifest = modelCatalogService.getPinnedManifest(run.getModelManifestId());

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", run.getId().toString());
        payload.put("areaId", run.getAreaId().toString());
        payload.put("datasetVersion", run.getDatasetVersion().toString());
        payload.put("modelVersion", run.getModelVersion());
        payload.put("manifestChecksum", manifest.getManifestChecksum());
        payload.put("attemptId", attempt.getId().toString());
        payload.put("batchCount", batchCount);
        payload.put("recordCount", recordCount);
        payload.put("priorityCount", priorityCount);
        payload.put("completedAt", now.toString());

        outboxRepository.save(new OutboxEventEntity(
                RabbitConfig.RK_ANALYSIS_COMPLETED,
                RabbitConfig.RK_ANALYSIS_COMPLETED,
                run.getId(),
                run.getId().toString(),
                toJson(payload)
        ));

        return mapper.toRunResponse(run, manifest.getManifestChecksum());
    }

    @Transactional
    public AnalysisRunResponse fail(UUID runId, FailRunRequest request) {
        AnalysisRunEntity run = lockRunOr404(runId);
        Instant now = Instant.now();
        RunAttemptEntity attempt = requireValidActiveLease(run, request.attemptId(), request.leaseToken(), now);

        attempt.setStatus(AttemptStatus.FAILED);
        attempt.setErrorCode(request.errorCode().trim());
        attempt.setErrorMessage(request.errorMessage());
        attempt.setFinishedAt(now);
        attemptRepository.save(attempt);

        // Partial results from failed attempts are NEVER linked to activeAttemptId
        run.setActiveAttemptId(null);
        run.setErrorCode(request.errorCode().trim());
        run.setErrorMessage(request.errorMessage());

        ModelManifestMetadataEntity manifest = modelCatalogService.getPinnedManifest(run.getModelManifestId());

        if (request.retryable() && attempt.getAttemptNumber() < run.getMaxAttempts()) {
            run.setStatus(AnalysisStatus.QUEUED);
            run.setProgress((short) 0);
            runRepository.save(run);

            Map<String, Object> retryPayload = new LinkedHashMap<>();
            retryPayload.put("runId", run.getId().toString());
            retryPayload.put("areaId", run.getAreaId().toString());
            retryPayload.put("datasetVersion", run.getDatasetVersion().toString());
            retryPayload.put("modelVersion", run.getModelVersion());
            retryPayload.put("manifestChecksum", manifest.getManifestChecksum());
            retryPayload.put("fromYear", run.getFromYear());
            retryPayload.put("fromWeek", run.getFromWeek());
            retryPayload.put("toYear", run.getToYear());
            retryPayload.put("toWeek", run.getToWeek());
            retryPayload.put("attemptNumber", attempt.getAttemptNumber() + 1);

            outboxRepository.save(new OutboxEventEntity(
                    RabbitConfig.RK_ANALYSIS_REQUESTED,
                    RabbitConfig.RK_ANALYSIS_REQUESTED,
                    run.getId(),
                    run.getId().toString(),
                    toJson(retryPayload)
            ));
        } else {
            run.setStatus(AnalysisStatus.FAILED);
            run.setCompletedAt(now);
            runRepository.save(run);

            enqueueFailedEvent(run, request.errorCode().trim(), request.errorMessage());
        }

        return mapper.toRunResponse(run, manifest.getManifestChecksum());
    }

    private AnalysisRunEntity lockRunOr404(UUID runId) {
        return runRepository.findByIdForUpdate(runId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Analysis run not found"));
    }

    private RunAttemptEntity requireValidActiveLease(
            AnalysisRunEntity run, UUID attemptId, UUID leaseToken, Instant now
    ) {
        if (run.getStatus() != AnalysisStatus.RUNNING) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Run is not in RUNNING state (current status: " + run.getStatus() + ")");
        }
        RunAttemptEntity attempt = attemptRepository.findByIdAndRunId(attemptId, run.getId())
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.CONFLICT, "Stale or unknown attemptId for this run"));
        if (attempt.getStatus() != AttemptStatus.ACTIVE) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Stale worker attempt (status: " + attempt.getStatus() + ")");
        }
        if (!attempt.getLeaseToken().equals(leaseToken)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Invalid or stale leaseToken");
        }
        if (!attempt.getLeaseExpiresAt().isAfter(now)) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Worker execution lease has expired");
        }
        return attempt;
    }

    private int resolveLeaseSeconds(Integer requested) {
        if (requested == null) {
            return properties.defaultLeaseSeconds();
        }
        if (requested < MIN_LEASE_SECONDS || requested > properties.maxLeaseSeconds()) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "leaseSeconds must be between " + MIN_LEASE_SECONDS + " and " + properties.maxLeaseSeconds());
        }
        return requested;
    }

    private PreparedPixelWeek validateAndPrepareRecord(
            AnalysisRunEntity run,
            SubmitBatchRequest.PixelWeekBatchItem item,
            Set<String> allowedDetectors,
            Set<String> allowedPredictors
    ) {
        int period = item.year() * 100 + item.week();
        int minPeriod = run.getFromYear() * 100 + run.getFromWeek();
        int maxPeriod = run.getToYear() * 100 + run.getToWeek();
        if (period < minPeriod || period > maxPeriod) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Record year/week is outside analysis run requested period");
        }
        LocalDate expectedWs = BatchChecksumUtil.expectedWeekStart(item.year(), item.week());
        if (item.weekStart() != null && !item.weekStart().equals(expectedWs)) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Record weekStart " + item.weekStart() + " does not match non-ISO calendar " + expectedWs);
        }
        if (!Double.isFinite(item.longitude()) || item.longitude() < -180.0 || item.longitude() > 180.0
                || !Double.isFinite(item.latitude()) || item.latitude() < -90.0 || item.latitude() > 90.0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Record coordinates out of WGS84 bounds");
        }

        List<DetectorScoreDto> scores = item.scores() != null ? item.scores() : List.of();
        for (DetectorScoreDto s : scores) {
            if (s.modelId() == null || s.modelId().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Detector modelId is required");
            }
            if ("persistence".equalsIgnoreCase(s.modelId().trim())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "persistence is a predictor and must not be submitted as an anomaly detector score");
            }
            if (!allowedDetectors.isEmpty() && !allowedDetectors.contains(s.modelId().trim())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Unknown detector modelId for pinned manifest: " + s.modelId());
            }
        }

        List<PredictorValueDto> preds = item.predictions() != null ? item.predictions() : List.of();
        for (PredictorValueDto p : preds) {
            if (p.predictorId() == null || p.predictorId().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Predictor predictorId is required");
            }
            if (!allowedPredictors.isEmpty() && !allowedPredictors.contains(p.predictorId().trim())) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST, "Unknown predictorId for pinned manifest: " + p.predictorId());
            }
        }

        return new PreparedPixelWeek(UUID.randomUUID(), expectedWs, item, scores, preds);
    }

    private void insertPixelWeekBatch(UUID runId, UUID attemptId, List<PreparedPixelWeek> rows) {
        if (rows.isEmpty()) return;
        jdbcTemplate.batchUpdate("""
                INSERT INTO pixel_week_result
                    (id, run_id, attempt_id, pixel_id, year, week, week_start,
                     longitude, latitude, evaluable, abstention_reason, consensus, priority)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                rows, 500, (PreparedStatement ps, PreparedPixelWeek r) -> {
                    SubmitBatchRequest.PixelWeekBatchItem item = r.item();
                    ps.setObject(1, r.resultId());
                    ps.setObject(2, runId);
                    ps.setObject(3, attemptId);
                    ps.setObject(4, item.pixelId());
                    ps.setShort(5, item.year().shortValue());
                    ps.setShort(6, item.week().shortValue());
                    ps.setObject(7, r.weekStart());
                    ps.setDouble(8, item.longitude());
                    ps.setDouble(9, item.latitude());
                    ps.setBoolean(10, item.evaluable());
                    if (item.abstentionReason() == null) ps.setNull(11, Types.VARCHAR);
                    else ps.setString(11, item.abstentionReason());
                    if (item.consensus() == null) ps.setNull(12, Types.SMALLINT);
                    else ps.setShort(12, item.consensus().shortValue());
                    if (item.priority() == null) ps.setNull(13, Types.VARCHAR);
                    else ps.setString(13, item.priority());
                });
    }

    private void insertDetectorScoresBatch(List<PreparedPixelWeek> rows) {
        List<ScoreRow> flat = new ArrayList<>();
        for (PreparedPixelWeek r : rows) {
            for (DetectorScoreDto s : r.scores()) {
                flat.add(new ScoreRow(UUID.randomUUID(), r.resultId(), s));
            }
        }
        if (flat.isEmpty()) return;
        jdbcTemplate.batchUpdate("""
                INSERT INTO model_score (id, result_id, model_id, score, threshold, flagged)
                VALUES (?, ?, ?, ?, ?, ?)
                """,
                flat, 500, (PreparedStatement ps, ScoreRow sr) -> {
                    ps.setObject(1, sr.id());
                    ps.setObject(2, sr.resultId());
                    ps.setString(3, sr.dto().modelId().trim());
                    if (sr.dto().score() == null) ps.setNull(4, Types.DOUBLE);
                    else ps.setDouble(4, sr.dto().score());
                    if (sr.dto().threshold() == null) ps.setNull(5, Types.DOUBLE);
                    else ps.setDouble(5, sr.dto().threshold());
                    if (sr.dto().flagged() == null) ps.setNull(6, Types.BOOLEAN);
                    else ps.setBoolean(6, sr.dto().flagged());
                });
    }

    private void insertPredictionsBatch(List<PreparedPixelWeek> rows) {
        List<PredRow> flat = new ArrayList<>();
        for (PreparedPixelWeek r : rows) {
            for (PredictorValueDto p : r.predictions()) {
                flat.add(new PredRow(UUID.randomUUID(), r.resultId(), p));
            }
        }
        if (flat.isEmpty()) return;
        jdbcTemplate.batchUpdate("""
                INSERT INTO prediction (id, result_id, predictor_id, ndvi_predicted, ndvi_observed)
                VALUES (?, ?, ?, ?, ?)
                """,
                flat, 500, (PreparedStatement ps, PredRow pr) -> {
                    ps.setObject(1, pr.id());
                    ps.setObject(2, pr.resultId());
                    ps.setString(3, pr.dto().predictorId().trim());
                    if (pr.dto().ndviPredicted() == null) ps.setNull(4, Types.DOUBLE);
                    else ps.setDouble(4, pr.dto().ndviPredicted());
                    if (pr.dto().ndviObserved() == null) ps.setNull(5, Types.DOUBLE);
                    else ps.setDouble(5, pr.dto().ndviObserved());
                });
    }

    private void insertMetricsBatch(UUID runId, UUID attemptId, List<MetricDto> metrics) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO metric (id, run_id, attempt_id, metric_name, model_id, period, split, value, sample_count)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """,
                metrics, 200, (PreparedStatement ps, MetricDto m) -> {
                    if (m.metricName() == null || m.modelId() == null || m.period() == null || m.split() == null) {
                        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Metric fields cannot be null");
                    }
                    ps.setObject(1, UUID.randomUUID());
                    ps.setObject(2, runId);
                    ps.setObject(3, attemptId);
                    ps.setString(4, m.metricName());
                    ps.setString(5, m.modelId());
                    ps.setString(6, m.period());
                    ps.setString(7, m.split());
                    if (m.value() == null) ps.setNull(8, Types.DOUBLE);
                    else ps.setDouble(8, m.value());
                    ps.setLong(9, m.sampleCount());
                });
    }

    private void enqueueFailedEvent(AnalysisRunEntity run, String errorCode, String errorMessage) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("runId", run.getId().toString());
        payload.put("areaId", run.getAreaId().toString());
        payload.put("datasetVersion", run.getDatasetVersion().toString());
        payload.put("modelVersion", run.getModelVersion());
        payload.put("errorCode", errorCode);
        payload.put("errorMessage", errorMessage);
        payload.put("failedAt", Instant.now().toString());

        outboxRepository.save(new OutboxEventEntity(
                RabbitConfig.RK_ANALYSIS_FAILED,
                RabbitConfig.RK_ANALYSIS_FAILED,
                run.getId(),
                run.getId().toString(),
                toJson(payload)
        ));
    }

    private String toJson(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize outbox payload", ex);
        }
    }

    private record ClaimOutcome(ClaimRunResponse response, ResponseStatusException error) {
        static ClaimOutcome ok(ClaimRunResponse r) { return new ClaimOutcome(r, null); }
        static ClaimOutcome fail(ResponseStatusException e) { return new ClaimOutcome(null, e); }
    }

    private record PreparedPixelWeek(
            UUID resultId,
            LocalDate weekStart,
            SubmitBatchRequest.PixelWeekBatchItem item,
            List<DetectorScoreDto> scores,
            List<PredictorValueDto> predictions
    ) {}

    private record ScoreRow(UUID id, UUID resultId, DetectorScoreDto dto) {}
    private record PredRow(UUID id, UUID resultId, PredictorValueDto dto) {}
}
