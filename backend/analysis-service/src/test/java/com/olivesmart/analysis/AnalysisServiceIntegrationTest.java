package com.olivesmart.analysis;

import com.olivesmart.analysis.client.ObservationDatasetClient;
import com.olivesmart.analysis.dto.ClaimRunRequest;
import com.olivesmart.analysis.dto.CompleteRunRequest;
import com.olivesmart.analysis.dto.CreateAnalysisRequest;
import com.olivesmart.analysis.dto.DetectorScoreDto;
import com.olivesmart.analysis.dto.FailRunRequest;
import com.olivesmart.analysis.dto.HeartbeatRequest;
import com.olivesmart.analysis.dto.MetricDto;
import com.olivesmart.analysis.dto.PredictorValueDto;
import com.olivesmart.analysis.dto.SubmitBatchRequest;
import com.olivesmart.analysis.entity.OutboxEventEntity;
import com.olivesmart.analysis.messaging.AnalysisOutboxPublisher;
import com.olivesmart.analysis.messaging.EventEnvelope;
import com.olivesmart.analysis.messaging.RabbitConfig;
import com.olivesmart.analysis.repository.AnalysisRunRepository;
import com.olivesmart.analysis.repository.DatasetCatalogRepository;
import com.olivesmart.analysis.repository.InboxEventRepository;
import com.olivesmart.analysis.repository.OutboxEventRepository;
import com.olivesmart.analysis.service.BatchChecksumUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.amqp.AmqpException;
import org.springframework.amqp.core.AmqpAdmin;
import org.springframework.amqp.core.Message;
import org.springframework.amqp.rabbit.core.RabbitTemplate;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestSecuritySupport.class)
class AnalysisServiceIntegrationTest {

    private static final UUID AREA_MEKNES = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID AREA_FES = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID DATASET_WEATHER_READY = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID DATASET_NO_WEATHER = UUID.fromString("22222222-2222-4222-8222-222222222222");
    private static final UUID DATASET_IMPORTING = UUID.fromString("33333333-3333-4333-8333-333333333333");
    private static final UUID DATASET_FES_READY = UUID.fromString("44444444-4444-4444-8444-444444444444");

    private static final UUID USER_AGRO = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID USER_LECTEUR = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID USER_ADMIN = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private TestSecuritySupport.TestJwtFactory jwtFactory;
    @Autowired private TestSecuritySupport.StubAuthAccessClient authAccessClient;
    @Autowired private TestSecuritySupport.StubObservationDatasetClient observationClient;
    @Autowired private TestSecuritySupport.StubMlModelRegistryClient mlClient;
    @Autowired private AnalysisRunRepository runRepository;
    @Autowired private OutboxEventRepository outboxRepository;
    @Autowired private InboxEventRepository inboxRepository;
    @Autowired private DatasetCatalogRepository catalogRepository;
    @Autowired private AnalysisOutboxPublisher outboxPublisher;
    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private AmqpAdmin amqpAdmin;

    @Value("${olivesmart.messaging.exchange}") private String exchangeName;
    @Value("${olivesmart.messaging.queue-dataset-imported}") private String queueDatasetImported;
    @Value("${olivesmart.messaging.queue-analysis-requested}") private String queueAnalysisRequested;
    @Value("${olivesmart.messaging.queue-analysis-completed}") private String queueAnalysisCompleted;
    @Value("${olivesmart.messaging.queue-analysis-failed}") private String queueAnalysisFailed;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("""
                TRUNCATE TABLE model_score, prediction, pixel_week_result, metric,
                               result_batch, run_attempt, analysis_run, model_manifest_metadata,
                               dataset_catalog, inbox_event, outbox_event CASCADE
                """);
        authAccessClient.reset();
        observationClient.reset();
        mlClient.reset();

        // Purge isolated test queues before each test
        amqpAdmin.purgeQueue(queueDatasetImported, true);
        amqpAdmin.purgeQueue(queueAnalysisRequested, true);
        amqpAdmin.purgeQueue(queueAnalysisCompleted, true);
        amqpAdmin.purgeQueue(queueAnalysisFailed, true);

        // Register realistic test datasets
        observationClient.register(new ObservationDatasetClient.DatasetMetadata(
                DATASET_WEATHER_READY, AREA_MEKNES, "READY", 2020, 2024,
                List.of(2020, 2021, 2022, 2023, 2024), 11173, 2904979, 2128814,
                "a".repeat(64), UUID.randomUUID(),
                new ObservationDatasetClient.DatasetMetadata.WeatherAvailability(
                        true, 1949, LocalDate.of(2019, 9, 1), LocalDate.of(2024, 12, 31),
                        List.of("Open-Meteo ERA5"), "b".repeat(64))
        ));
        observationClient.register(new ObservationDatasetClient.DatasetMetadata(
                DATASET_NO_WEATHER, AREA_MEKNES, "READY", 2020, 2024,
                List.of(2020, 2021, 2022, 2023, 2024), 11173, 2904979, 2128814,
                "c".repeat(64), null,
                new ObservationDatasetClient.DatasetMetadata.WeatherAvailability(
                        false, 0, null, null, List.of(), null)
        ));
        observationClient.register(new ObservationDatasetClient.DatasetMetadata(
                DATASET_IMPORTING, AREA_MEKNES, "IMPORTING", 2020, 2024,
                List.of(2020, 2021, 2022, 2023, 2024), 100, 1000, 900,
                "d".repeat(64), null,
                new ObservationDatasetClient.DatasetMetadata.WeatherAvailability(
                        true, 1949, LocalDate.of(2019, 9, 1), LocalDate.of(2024, 12, 31),
                        List.of("Open-Meteo ERA5"), "e".repeat(64))
        ));
        observationClient.register(new ObservationDatasetClient.DatasetMetadata(
                DATASET_FES_READY, AREA_FES, "READY", 2020, 2024,
                List.of(2020, 2021, 2022, 2023, 2024), 500, 10000, 9000,
                "f".repeat(64), null,
                new ObservationDatasetClient.DatasetMetadata.WeatherAvailability(
                        true, 1949, LocalDate.of(2019, 9, 1), LocalDate.of(2024, 12, 31),
                        List.of("Open-Meteo ERA5"), "0".repeat(64))
        ));

        authAccessClient.grant(USER_AGRO, AREA_MEKNES, Set.of("AGRONOME"));
        authAccessClient.grant(USER_LECTEUR, AREA_MEKNES, Set.of("LECTEUR"));
    }

    @Test
    void jwtSecurityAndTokenIsolation() throws Exception {
        // Missing JWT -> 401
        mockMvc.perform(get("/api/v1/analyses")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/internal/analyses/" + UUID.randomUUID() + "/priorities"))
                .andExpect(status().isUnauthorized());

        // Expired JWT -> 401
        mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer " + jwtFactory.expiredUserToken(USER_AGRO, List.of("AGRONOME"))))
                .andExpect(status().isUnauthorized());

        // Wrong audience -> 401
        mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer " + jwtFactory.wrongAudienceUserToken(USER_AGRO, List.of("AGRONOME"))))
                .andExpect(status().isUnauthorized());

        // ID token rejected -> 401
        mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer " + jwtFactory.idToken(USER_AGRO, List.of("AGRONOME"))))
                .andExpect(status().isUnauthorized());

        // Service token rejected on human API -> 401 (rejected by humanJwtDecoder audience/token_kind)
        String workerToken = jwtFactory.serviceToken("ml-service-client", "run:execute");
        mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer " + workerToken))
                .andExpect(status().isUnauthorized());

        // Human token rejected on internal worker API -> 401 (rejected by internalJwtDecoder audience/token_kind)
        String agroToken = jwtFactory.userToken(USER_AGRO, List.of("AGRONOME"));
        mockMvc.perform(post("/internal/runs/" + UUID.randomUUID() + "/claim")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"workerId\":\"ml-1\"}"))
                .andExpect(status().isUnauthorized());

        // Actuator health accessible locally without exposing details
        mockMvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void studyAreaAuthorizationAdminNonBypassAndFailClosed() throws Exception {
        CreateAnalysisRequest validReq = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2024, 6, 2024, 52);

        // LECTEUR cannot launch analyses -> 403
        mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + jwtFactory.userToken(USER_LECTEUR, List.of("LECTEUR")))
                        .header("Idempotency-Key", "k-lecteur")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isForbidden());

        // AGRONOME without grant for AREA_FES -> 403
        CreateAnalysisRequest fesReq = new CreateAnalysisRequest(
                AREA_FES, DATASET_FES_READY, "V5", 2024, 6, 2024, 52);
        mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + jwtFactory.userToken(USER_AGRO, List.of("AGRONOME")))
                        .header("Idempotency-Key", "k-no-grant")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(fesReq)))
                .andExpect(status().isForbidden());

        // Authorized AGRONOME creates analysis in AREA_MEKNES -> 202
        UUID runId = createRunAsAgro(validReq, "k-meknes-1");

        // ADMIN WITHOUT study-area grant CANNOT read AREA_MEKNES analysis -> 403
        String adminToken = jwtFactory.userToken(USER_ADMIN, List.of("ADMIN"));
        mockMvc.perform(get("/api/v1/analyses/" + runId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        // Listing analyses filters out unauthorized areas
        mockMvc.perform(get("/api/v1/analyses")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(0));

        // Granting AREA_MEKNES to ADMIN allows reading
        authAccessClient.grant(USER_ADMIN, AREA_MEKNES, Set.of("ADMIN"));
        mockMvc.perform(get("/api/v1/analyses/" + runId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(runId.toString()));

        // Revoked grant / disabled user denied -> 403
        authAccessClient.deny(USER_LECTEUR, AREA_MEKNES);
        mockMvc.perform(get("/api/v1/analyses/" + runId)
                        .header("Authorization", "Bearer " + jwtFactory.userToken(USER_LECTEUR, List.of("LECTEUR"))))
                .andExpect(status().isForbidden());

        // Auth Service unavailable -> fail closed with 503
        authAccessClient.setUnavailable(true);
        mockMvc.perform(get("/api/v1/analyses/" + runId)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void analysisCreationValidationIdempotencyAndModelCompatibility() throws Exception {
        String agroToken = jwtFactory.userToken(USER_AGRO, List.of("AGRONOME"));

        // Non-READY dataset rejected with 409
        CreateAnalysisRequest importingReq = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_IMPORTING, "V5", 2024, 6, 2024, 52);
        mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + agroToken)
                        .header("Idempotency-Key", "k-importing")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(importingReq)))
                .andExpect(status().isConflict());

        // Missing weather for weather-requiring model V5 -> 400
        CreateAnalysisRequest noWeatherReq = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_NO_WEATHER, "V5", 2024, 6, 2024, 52);
        mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + agroToken)
                        .header("Idempotency-Key", "k-no-weather")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(noWeatherReq)))
                .andExpect(status().isBadRequest());

        // Insufficient historical years (fromYear=2020 < minHistoryYears=2) -> 400
        CreateAnalysisRequest badHistoryReq = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2020, 1, 2020, 52);
        mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + agroToken)
                        .header("Idempotency-Key", "k-bad-history")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badHistoryReq)))
                .andExpect(status().isBadRequest());

        // Unknown model -> 400
        CreateAnalysisRequest unknownModelReq = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "UNKNOWN_V99", 2024, 6, 2024, 52);
        mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + agroToken)
                        .header("Idempotency-Key", "k-unknown-model")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unknownModelReq)))
                .andExpect(status().isBadRequest());

        // Unavailable ML registry -> 503 on both /api/v1/models and POST /api/v1/analyses
        mlClient.setUnavailable(true);
        mockMvc.perform(get("/api/v1/models")
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isServiceUnavailable());
        CreateAnalysisRequest validReq = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2024, 6, 2024, 52);
        mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + agroToken)
                        .header("Idempotency-Key", "k-ml-down")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isServiceUnavailable());

        // Restore ML registry -> GET /api/v1/models returns V5
        mlClient.setUnavailable(false);
        mockMvc.perform(get("/api/v1/models")
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].modelVersion").value("V5"))
                .andExpect(jsonPath("$[0].detectorIds.length()").value(7))
                .andExpect(jsonPath("$[0].predictorIds.length()").value(4));

        // Valid creation -> 202 QUEUED + outbox event
        UUID runId = createRunAsAgro(validReq, "k-idemp-1");
        assertThat(runRepository.count()).isEqualTo(1);
        assertThat(outboxRepository.count()).isEqualTo(1);

        // Idempotent replay with same key & payload returns same run ID, no extra rows
        UUID replayId = createRunAsAgro(validReq, "k-idemp-1");
        assertThat(replayId).isEqualTo(runId);
        assertThat(runRepository.count()).isEqualTo(1);

        // Same key with DIFFERENT payload -> 409 Conflict
        CreateAnalysisRequest diffReq = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2024, 10, 2024, 52);
        mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + agroToken)
                        .header("Idempotency-Key", "k-idemp-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(diffReq)))
                .andExpect(status().isConflict());
    }

    @Test
    void workerExecutionLeaseExpiryStaleRejectionBatchesCompletionAndResults() throws Exception {
        CreateAnalysisRequest req = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2024, 6, 2024, 52);
        UUID runId = createRunAsAgro(req, "k-lifecycle");

        String workerToken = jwtFactory.serviceToken("ml-service-client", "run:execute");
        String alertToken = jwtFactory.serviceToken("alert-service-client", "result:read");
        String agroToken = jwtFactory.userToken(USER_AGRO, List.of("AGRONOME"));

        // 1. Worker 1 claims exclusive lease
        JsonNode claim1 = claimRun(runId, workerToken, "worker-1", 30);
        UUID attempt1Id = UUID.fromString(claim1.get("attemptId").asText());
        UUID lease1 = UUID.fromString(claim1.get("leaseToken").asText());
        assertThat(claim1.get("attemptNumber").asInt()).isEqualTo(1);

        // 2. Concurrent claim by Worker 2 rejected -> 409
        mockMvc.perform(post("/internal/runs/" + runId + "/claim")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ClaimRunRequest("worker-2", 30))))
                .andExpect(status().isConflict());

        // 3. Heartbeat updates progress & extends lease
        mockMvc.perform(post("/internal/runs/" + runId + "/heartbeat")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new HeartbeatRequest(attempt1Id, lease1, 25, 30))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.progress").value(25));

        // 4. Force lease expiry -> Worker 2 takes over as Attempt 2
        jdbcTemplate.update(
                "UPDATE run_attempt SET lease_expires_at = now() - interval '5 seconds' WHERE id = ?",
                attempt1Id);

        JsonNode claim2 = claimRun(runId, workerToken, "worker-2", 60);
        UUID attempt2Id = UUID.fromString(claim2.get("attemptId").asText());
        UUID lease2 = UUID.fromString(claim2.get("leaseToken").asText());
        assertThat(claim2.get("attemptNumber").asInt()).isEqualTo(2);

        // 5. Stale Worker 1 rejected on heartbeat, batch, complete -> 409
        mockMvc.perform(post("/internal/runs/" + runId + "/heartbeat")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new HeartbeatRequest(attempt1Id, lease1, 50, 30))))
                .andExpect(status().isConflict());

        // 6. Detector/predictor guard: persistence MUST be rejected as an anomaly detector -> 400
        UUID p1 = UUID.fromString("00000000-0000-4000-8000-100000000001");
        UUID p2 = UUID.fromString("00000000-0000-4000-8000-100000000002");
        UUID p3 = UUID.fromString("00000000-0000-4000-8000-100000000003");

        SubmitBatchRequest.PixelWeekBatchItem badPersistenceDetector = new SubmitBatchRequest.PixelWeekBatchItem(
                p1, 2024, 16, BatchChecksumUtil.expectedWeekStart(2024, 16), -5.35, 33.84,
                true, null, 1, "LOW",
                List.of(new DetectorScoreDto("persistence", 0.9, 0.5, true)),
                List.of()
        );
        String badChecksum = BatchChecksumUtil.computeBatchChecksum(List.of(badPersistenceDetector));
        mockMvc.perform(put("/internal/runs/" + runId + "/batches/bad-persistence")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new SubmitBatchRequest(attempt2Id, lease2, badChecksum, 40, List.of(badPersistenceDetector)))))
                .andExpect(status().isBadRequest());

        // 7. Wrong checksum rejected -> 400
        List<SubmitBatchRequest.PixelWeekBatchItem> batch1Records = List.of(
                buildFullV5Record(p1, 2024, 16, -5.35, 33.84, 5, "HIGH"),
                buildFullV5Record(p2, 2024, 16, -5.34, 33.85, 3, "MEDIUM"),
                // Abstained record with nulls preserved
                new SubmitBatchRequest.PixelWeekBatchItem(
                        p3, 2024, 16, BatchChecksumUtil.expectedWeekStart(2024, 16), -5.33, 33.86,
                        false, "INSUFFICIENT_OBSERVATIONS", null, null,
                        List.of(),
                        List.of(new PredictorValueDto("persistence", null, null))
                )
        );
        String validChecksum = BatchChecksumUtil.computeBatchChecksum(batch1Records);
        mockMvc.perform(put("/internal/runs/" + runId + "/batches/batch-001")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new SubmitBatchRequest(attempt2Id, lease2, "0".repeat(64), 60, batch1Records))))
                .andExpect(status().isBadRequest());

        // 8. Valid batch accepted -> 200 (duplicate=false)
        mockMvc.perform(put("/internal/runs/" + runId + "/batches/batch-001")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new SubmitBatchRequest(attempt2Id, lease2, validChecksum, 80, batch1Records))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(false))
                .andExpect(jsonPath("$.recordCount").value(3));

        // 9. Duplicate delivery of identical batch -> 200 (duplicate=true), no extra rows
        mockMvc.perform(put("/internal/runs/" + runId + "/batches/batch-001")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new SubmitBatchRequest(attempt2Id, lease2, validChecksum, 80, batch1Records))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.duplicate").value(true));

        // 10. Conflicting content for existing batchId -> 409 Conflict
        List<SubmitBatchRequest.PixelWeekBatchItem> conflicting = List.of(
                buildFullV5Record(p1, 2024, 16, -5.35, 33.84, 7, "CRITICAL"));
        String conflictingChecksum = BatchChecksumUtil.computeBatchChecksum(conflicting);
        mockMvc.perform(put("/internal/runs/" + runId + "/batches/batch-001")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new SubmitBatchRequest(attempt2Id, lease2, conflictingChecksum, 80, conflicting))))
                .andExpect(status().isConflict());

        // 11. Running analysis MUST NOT expose results yet -> 409
        mockMvc.perform(get("/api/v1/analyses/" + runId + "/map?year=2024&week=16")
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/internal/analyses/" + runId + "/priorities")
                        .header("Authorization", "Bearer " + alertToken))
                .andExpect(status().isConflict());

        // 12. Invalid completion count mismatch rejected -> 409
        mockMvc.perform(post("/internal/runs/" + runId + "/complete")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CompleteRunRequest(attempt2Id, lease2, 1, 999, List.of()))))
                .andExpect(status().isConflict());

        // 13. Valid completion -> 200 COMPLETED + analysis.completed.v1 outbox event
        List<MetricDto> metrics = List.of(
                new MetricDto("rmse", "xgboost_with_weather", "2024", "test", 0.0412, 3),
                new MetricDto("rmse", "persistence", "2024", "test", 0.0685, 3)
        );
        mockMvc.perform(post("/internal/runs/" + runId + "/complete")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CompleteRunRequest(attempt2Id, lease2, 1, 3, metrics))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.progress").value(100));

        // 14. Paginated GeoJSON map traversal (limit=2 -> 2 pages, 3 unique pixels, nulls preserved)
        MvcResult page1Res = mockMvc.perform(get("/api/v1/analyses/" + runId + "/map?year=2024&week=16&limit=2")
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("FeatureCollection"))
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.nextCursor").value(p2.toString()))
                .andReturn();
        JsonNode page1 = objectMapper.readTree(page1Res.getResponse().getContentAsString());

        MvcResult page2Res = mockMvc.perform(get("/api/v1/analyses/" + runId + "/map?year=2024&week=16&limit=2&cursor=" + p2)
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.nextCursor").isEmpty())
                .andExpect(jsonPath("$.features[0].properties.evaluable").value(false))
                .andExpect(jsonPath("$.features[0].properties.abstentionReason").value("INSUFFICIENT_OBSERVATIONS"))
                .andExpect(jsonPath("$.features[0].properties.consensus").isEmpty())
                .andReturn();
        JsonNode page2 = objectMapper.readTree(page2Res.getResponse().getContentAsString());

        Set<String> seenPixels = new HashSet<>();
        page1.get("features").forEach(f -> seenPixels.add(f.get("id").asText()));
        page2.get("features").forEach(f -> seenPixels.add(f.get("id").asText()));
        assertThat(seenPixels).containsExactlyInAnyOrder(p1.toString(), p2.toString(), p3.toString());

        // 15. Pixel timeline exposes 7 detectors & 4 predictors separately
        mockMvc.perform(get("/api/v1/analyses/" + runId + "/pixels/" + p1)
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.points[0].scores.length()").value(7))
                .andExpect(jsonPath("$.points[0].predictions.length()").value(4));

        // 16. Metrics endpoint
        mockMvc.perform(get("/api/v1/analyses/" + runId + "/metrics")
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2));

        // 17. Streaming CSV export
        MvcResult asyncExport = mockMvc.perform(get("/api/v1/analyses/" + runId + "/export")
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult csvRes = mockMvc.perform(asyncDispatch(asyncExport))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
                .andReturn();
        String csv = csvRes.getResponse().getContentAsString();
        assertThat(csv).startsWith("pixel_id,year,week,week_start,longitude,latitude,evaluable,abstention_reason,consensus,priority\n");
        assertThat(csv.lines().count()).isEqualTo(4); // header + 3 rows

        // 18. Internal priorities endpoint requires result:read (run:execute denied with 403)
        mockMvc.perform(get("/internal/analyses/" + runId + "/priorities")
                        .header("Authorization", "Bearer " + workerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/internal/analyses/" + runId + "/priorities?limit=1")
                        .header("Authorization", "Bearer " + alertToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.items[0].priority").value("HIGH"));
    }

    @Test
    void failedRunIsolatesPartialResultsAndHandlesRetries() throws Exception {
        CreateAnalysisRequest req = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2024, 6, 2024, 52);
        UUID runId = createRunAsAgro(req, "k-fail-test");
        String workerToken = jwtFactory.serviceToken("ml-service-client", "run:execute");
        String agroToken = jwtFactory.userToken(USER_AGRO, List.of("AGRONOME"));

        // Attempt 1 submits partial batch then fails retryably -> returns to QUEUED
        JsonNode claim1 = claimRun(runId, workerToken, "worker-1", 60);
        UUID a1 = UUID.fromString(claim1.get("attemptId").asText());
        UUID l1 = UUID.fromString(claim1.get("leaseToken").asText());

        UUID p1 = UUID.fromString("00000000-0000-4000-8000-200000000001");
        List<SubmitBatchRequest.PixelWeekBatchItem> partial = List.of(
                buildFullV5Record(p1, 2024, 16, -5.35, 33.84, 4, "HIGH"));
        mockMvc.perform(put("/internal/runs/" + runId + "/batches/partial-1")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new SubmitBatchRequest(a1, l1, BatchChecksumUtil.computeBatchChecksum(partial), 30, partial))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/internal/runs/" + runId + "/fail")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new FailRunRequest(a1, l1, "WORKER_OOM", "Transient worker crash", true))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("QUEUED"));

        // Attempt 2 claims and fails terminally -> FAILED
        JsonNode claim2 = claimRun(runId, workerToken, "worker-2", 60);
        UUID a2 = UUID.fromString(claim2.get("attemptId").asText());
        UUID l2 = UUID.fromString(claim2.get("leaseToken").asText());
        assertThat(claim2.get("attemptNumber").asInt()).isEqualTo(2);

        mockMvc.perform(post("/internal/runs/" + runId + "/fail")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new FailRunRequest(a2, l2, "MODEL_ERROR", "Fatal error", false))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"));

        // Failed run MUST NOT expose Attempt 1 partial results
        mockMvc.perform(get("/api/v1/analyses/" + runId + "/map?year=2024&week=16")
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isConflict());
        mockMvc.perform(get("/api/v1/analyses/" + runId + "/export")
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isConflict());
    }

    @Test
    void maxAttemptsExhaustionTransitionsRunToFailed() throws Exception {
        CreateAnalysisRequest req = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2024, 6, 2024, 52);
        UUID runId = createRunAsAgro(req, "k-max-attempts");
        String workerToken = jwtFactory.serviceToken("ml-service-client", "run:execute");
        String agroToken = jwtFactory.userToken(USER_AGRO, List.of("AGRONOME"));

        // Exhaust all 3 configured attempts via expired leases
        for (int i = 1; i <= 3; i++) {
            JsonNode claim = claimRun(runId, workerToken, "worker-" + i, 30);
            assertThat(claim.get("attemptNumber").asInt()).isEqualTo(i);
            UUID attemptId = UUID.fromString(claim.get("attemptId").asText());
            jdbcTemplate.update(
                    "UPDATE run_attempt SET lease_expires_at = now() - interval '5 seconds' WHERE id = ?",
                    attemptId);
        }

        // 4th claim exceeds maxAttempts -> 409 and run transitions durably to FAILED
        mockMvc.perform(post("/internal/runs/" + runId + "/claim")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ClaimRunRequest("worker-4", 30))))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/api/v1/analyses/" + runId)
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("FAILED"))
                .andExpect(jsonPath("$.errorCode").value("MAX_ATTEMPTS_EXCEEDED"));
    }

    @Test
    void rabbitMqOutboxPublicationConsumptionDeduplicationAndBrokerRecovery() throws Exception {
        // 1. Outbox -> RabbitMQ real publication to isolated test queue
        CreateAnalysisRequest req = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2024, 6, 2024, 52);
        UUID runId = createRunAsAgro(req, "k-rabbit-1");

        outboxPublisher.publishPendingBatch();

        Message msg = rabbitTemplate.receive(queueAnalysisRequested, 5000);
        assertThat(msg).isNotNull();
        JsonNode env = objectMapper.readTree(new String(msg.getBody(), StandardCharsets.UTF_8));
        assertThat(env.get("eventType").asText()).isEqualTo("analysis.requested.v1");
        assertThat(env.get("producer").asText()).isEqualTo("analysis-service");
        assertThat(env.get("payload").get("runId").asText()).isEqualTo(runId.toString());

        List<OutboxEventEntity> unpublished = outboxRepository.findAll().stream()
                .filter(e -> e.getPublishedAt() == null).toList();
        assertThat(unpublished).isEmpty();

        // 2. Duplicate dataset.imported.v1 consumption -> updates dataset_catalog once, never auto-launches analyses
        UUID eventId = UUID.randomUUID();
        UUID importedDatasetId = UUID.randomUUID();
        EventEnvelope dsEvent = new EventEnvelope(
                eventId, "dataset.imported.v1", "1.0", Instant.now(), importedDatasetId.toString(),
                "observation-service",
                Map.of(
                        "datasetVersion", importedDatasetId.toString(),
                        "areaId", AREA_MEKNES.toString(),
                        "rows", 2904979,
                        "validRows", 2128814,
                        "pixels", 11173,
                        "weatherDays", 1949
                )
        );
        String dsJson = objectMapper.writeValueAsString(dsEvent);

        // Publish same event twice to simulate duplicate delivery
        rabbitTemplate.convertAndSend(exchangeName, RabbitConfig.RK_DATASET_IMPORTED, dsJson);
        rabbitTemplate.convertAndSend(exchangeName, RabbitConfig.RK_DATASET_IMPORTED, dsJson);

        // Wait up to 5s for async listener
        long deadline = System.currentTimeMillis() + 5000;
        while (System.currentTimeMillis() < deadline && !catalogRepository.existsById(importedDatasetId)) {
            Thread.sleep(100);
        }
        Thread.sleep(300); // allow duplicate message to settle

        assertThat(catalogRepository.findById(importedDatasetId)).isPresent();
        assertThat(catalogRepository.findById(importedDatasetId).get().getWeatherDays()).isEqualTo(1949L);
        assertThat(inboxRepository.existsById(eventId)).isTrue();
        // Verify no automatic analysis run was launched (still only our 1 explicitly created run)
        assertThat(runRepository.count()).isEqualTo(1);

        // 3. Broker unavailability -> outbox retains unpublished row, increments retry_count, then recovers
        OutboxEventEntity recoveryEvent = outboxRepository.save(new OutboxEventEntity(
                RabbitConfig.RK_ANALYSIS_FAILED,
                RabbitConfig.RK_ANALYSIS_FAILED,
                runId,
                runId.toString(),
                "{\"runId\":\"" + runId + "\",\"errorCode\":\"TEST\"}"
        ));

        RabbitTemplate failingTemplate = mock(RabbitTemplate.class);
        doThrow(new AmqpException("Broker temporarily unreachable"))
                .when(failingTemplate).send(anyString(), anyString(), any(Message.class), any());

        AnalysisOutboxPublisher failingPublisher = new AnalysisOutboxPublisher(
                outboxRepository, failingTemplate, exchangeName, 5000);
        failingPublisher.publishPendingBatch();

        OutboxEventEntity afterFailure = outboxRepository.findById(recoveryEvent.getId()).orElseThrow();
        assertThat(afterFailure.getPublishedAt()).isNull();
        assertThat(afterFailure.getRetryCount()).isEqualTo(1);
        assertThat(afterFailure.getLastError()).contains("Broker temporarily unreachable");

        // Now recover with real RabbitTemplate
        outboxPublisher.publishPendingBatch();

        OutboxEventEntity afterRecovery = outboxRepository.findById(recoveryEvent.getId()).orElseThrow();
        assertThat(afterRecovery.getPublishedAt()).isNotNull();
        Message failedMsg = rabbitTemplate.receive(queueAnalysisFailed, 5000);
        assertThat(failedMsg).isNotNull();
    }

    @Test
    void completedEventIncludesExactSustainedPriorityCount() throws Exception {
        CreateAnalysisRequest req = new CreateAnalysisRequest(
                AREA_MEKNES, DATASET_WEATHER_READY, "V5", 2024, 16, 2024, 16);
        UUID runId = createRunAsAgro(req, "k-priority-count");
        String workerToken = jwtFactory.serviceToken("ml-service-client", "run:execute");

        JsonNode claim = claimRun(runId, workerToken, "worker-pcount", 60);
        UUID attemptId = UUID.fromString(claim.get("attemptId").asText());
        UUID leaseToken = UUID.fromString(claim.get("leaseToken").asText());

        UUID p1 = UUID.fromString("00000000-0000-4000-8000-700000000001");
        UUID p2 = UUID.fromString("00000000-0000-4000-8000-700000000002");
        UUID p3 = UUID.fromString("00000000-0000-4000-8000-700000000003");
        UUID p4 = UUID.fromString("00000000-0000-4000-8000-700000000004");

        List<SubmitBatchRequest.PixelWeekBatchItem> records = List.of(
                buildFullV5Record(p1, 2024, 16, -5.35, 33.84, 5, "SUSTAINED_PRIORITY"),
                buildFullV5Record(p2, 2024, 16, -5.34, 33.85, 4, "SUSTAINED_PRIORITY"),
                buildFullV5Record(p3, 2024, 16, -5.33, 33.86, 3, "CONSENSUS_ONLY"),
                new SubmitBatchRequest.PixelWeekBatchItem(
                        p4, 2024, 16, BatchChecksumUtil.expectedWeekStart(2024, 16),
                        -5.32, 33.87, false, "INSUFFICIENT_OBSERVATIONS", null, "ABSTAINED",
                        List.of(), List.of())
        );

        mockMvc.perform(put("/internal/runs/" + runId + "/batches/batch-priority")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new SubmitBatchRequest(attemptId, leaseToken,
                                        BatchChecksumUtil.computeBatchChecksum(records), 90, records))))
                .andExpect(status().isOk());

        mockMvc.perform(post("/internal/runs/" + runId + "/complete")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new CompleteRunRequest(attemptId, leaseToken, 1, 4, List.of()))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COMPLETED"));

        List<OutboxEventEntity> completedEvents = outboxRepository.findAll().stream()
                .filter(e -> RabbitConfig.RK_ANALYSIS_COMPLETED.equals(e.getEventType())
                        && runId.equals(e.getAggregateId()))
                .toList();
        assertThat(completedEvents).hasSize(1);
        JsonNode payload = objectMapper.readTree(completedEvents.get(0).getPayload());
        assertThat(payload.get("recordCount").asLong()).isEqualTo(4L);
        assertThat(payload.get("priorityCount").asLong()).isEqualTo(2L);
    }

    private UUID createRunAsAgro(CreateAnalysisRequest req, String key) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/analyses")
                        .header("Authorization", "Bearer " + jwtFactory.userToken(USER_AGRO, List.of("AGRONOME")))
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andReturn();
        return UUID.fromString(objectMapper.readTree(res.getResponse().getContentAsString()).get("id").asText());
    }

    private JsonNode claimRun(UUID runId, String workerToken, String workerId, int leaseSec) throws Exception {
        MvcResult res = mockMvc.perform(post("/internal/runs/" + runId + "/claim")
                        .header("Authorization", "Bearer " + workerToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new ClaimRunRequest(workerId, leaseSec))))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private static SubmitBatchRequest.PixelWeekBatchItem buildFullV5Record(
            UUID pixelId, int year, int week, double lon, double lat, int consensus, String priority
    ) {
        List<DetectorScoreDto> scores = TestSecuritySupport.V5_DETECTORS.stream()
                .map(id -> new DetectorScoreDto(id, 0.82, 0.70, true))
                .toList();
        List<PredictorValueDto> preds = TestSecuritySupport.V5_PREDICTORS.stream()
                .map(id -> new PredictorValueDto(id, 0.45, 0.31))
                .toList();
        return new SubmitBatchRequest.PixelWeekBatchItem(
                pixelId, year, week, BatchChecksumUtil.expectedWeekStart(year, week),
                lon, lat, true, null, consensus, priority, scores, preds
        );
    }
}
