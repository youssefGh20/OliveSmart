package com.olivesmart.alert;

import com.olivesmart.alert.client.AnalysisPriorityClient;
import com.olivesmart.alert.dto.AnalysisCompletedEvent;
import com.olivesmart.alert.dto.ReviewAlertRequest;
import com.olivesmart.alert.entity.InboxEntity;
import com.olivesmart.alert.entity.InboxStatus;
import com.olivesmart.alert.repository.AlertAuditRepository;
import com.olivesmart.alert.repository.AlertRepository;
import com.olivesmart.alert.repository.AlertReviewRepository;
import com.olivesmart.alert.repository.InboxRepository;
import com.olivesmart.alert.service.AlertIngestionService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestAlertSecuritySupport.class)
class AlertServiceIntegrationTest {

    private static final UUID AREA_MEKNES = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID AREA_FES = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID DATASET_ID = UUID.fromString("1fbe60a3-1301-45be-8da6-b7ada8743f0b");

    private static final UUID USER_AGRO = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
    private static final UUID USER_LECTEUR = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbbb");
    private static final UUID USER_ADMIN = UUID.fromString("cccccccc-cccc-4ccc-8ccc-cccccccccccc");

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private AlertIngestionService ingestionService;
    @Autowired private AlertRepository alertRepository;
    @Autowired private AlertReviewRepository reviewRepository;
    @Autowired private AlertAuditRepository auditRepository;
    @Autowired private InboxRepository inboxRepository;
    @Autowired private TestAlertSecuritySupport.TestJwtFactory jwtFactory;
    @Autowired private TestAlertSecuritySupport.StubAuthAccessClient authAccessClient;
    @Autowired private TestAlertSecuritySupport.StubAnalysisPriorityClient priorityClient;
    @Autowired private RabbitTemplate rabbitTemplate;
    @Autowired private AmqpAdmin amqpAdmin;

    @Value("${olivesmart.messaging.exchange}") private String exchangeName;
    @Value("${olivesmart.messaging.queue-analysis-completed}") private String queueCompleted;
    @Value("${olivesmart.messaging.routing-analysis-completed}") private String routingCompleted;

    @BeforeEach
    void setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE alert_review, alert_audit, alert, inbox CASCADE");
        authAccessClient.reset();
        priorityClient.reset();
        amqpAdmin.purgeQueue(queueCompleted, true);
        amqpAdmin.purgeQueue(queueCompleted + ".dlq", true);

        authAccessClient.grant(USER_AGRO, AREA_MEKNES, Set.of("AGRONOME"));
        authAccessClient.grant(USER_LECTEUR, AREA_MEKNES, Set.of("LECTEUR"));
    }

    @Test
    void multiPageIngestionDuplicatePriorityDeduplicationAndDuplicateEventDelivery() {
        UUID runId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID p1 = UUID.fromString("00000000-0000-4000-8000-100000000001");
        UUID p2 = UUID.fromString("00000000-0000-4000-8000-100000000002");
        UUID p3 = UUID.fromString("00000000-0000-4000-8000-100000000003");
        UUID abstainedPixel = UUID.fromString("00000000-0000-4000-8000-100000000099");

        // Page 1: p1, p2, plus an abstained row & non-priority consensus row (must be ignored)
        priorityClient.registerPage(runId, null, new AnalysisPriorityClient.PriorityPage(
                runId, AREA_MEKNES, DATASET_ID, "V5", 4, "2024:16:" + p2,
                List.of(
                        priorityItem(p1, 2024, 16, LocalDate.of(2024, 4, 15), -5.35, 33.84, true, "SUSTAINED_PRIORITY"),
                        priorityItem(p2, 2024, 16, LocalDate.of(2024, 4, 15), -5.34, 33.85, true, "SUSTAINED_PRIORITY"),
                        priorityItem(abstainedPixel, 2024, 16, LocalDate.of(2024, 4, 15), -5.33, 33.86, false, "SUSTAINED_PRIORITY"),
                        priorityItem(p3, 2024, 15, LocalDate.of(2024, 4, 8), -5.33, 33.86, true, "CONSENSUS")
                )));

        // Page 2: duplicate p2 (must NOT create duplicate alert or audit) + new p3
        priorityClient.registerPage(runId, "2024:16:" + p2, new AnalysisPriorityClient.PriorityPage(
                runId, AREA_MEKNES, DATASET_ID, "V5", 2, null,
                List.of(
                        priorityItem(p2, 2024, 16, LocalDate.of(2024, 4, 15), -5.34, 33.85, true, "SUSTAINED_PRIORITY"),
                        priorityItem(p3, 2024, 16, LocalDate.of(2024, 4, 15), -5.33, 33.86, true, "SUSTAINED_PRIORITY")
                )));

        AnalysisCompletedEvent event = completedEvent(eventId, runId, AREA_MEKNES, 3L);
        AlertIngestionService.IngestionResult first = ingestionService.processEvent(event);
        assertThat(first.alreadyCompleted()).isFalse();
        assertThat(first.pagesProcessed()).isEqualTo(2);
        assertThat(first.newlyCreatedAlerts()).isEqualTo(3L);
        assertThat(first.totalRunAlerts()).isEqualTo(3L);

        assertThat(alertRepository.countByRunId(runId)).isEqualTo(3L);
        assertThat(auditRepository.count()).isEqualTo(3L);
        InboxEntity inbox = inboxRepository.findById(eventId).orElseThrow();
        assertThat(inbox.getStatus()).isEqualTo(InboxStatus.DONE);
        assertThat(inbox.getCursor()).isNull();

        // Duplicate delivery of the exact same eventId -> safely ignored without fetching Analysis Service again
        int fetchesBefore = priorityClient.getTotalFetches();
        AlertIngestionService.IngestionResult dup = ingestionService.processEvent(event);
        assertThat(dup.alreadyCompleted()).isTrue();
        assertThat(priorityClient.getTotalFetches()).isEqualTo(fetchesBefore);
        assertThat(alertRepository.countByRunId(runId)).isEqualTo(3L);
        assertThat(auditRepository.count()).isEqualTo(3L);
    }

    @Test
    void zeroPriorityCompletedAnalysisMarksInboxDoneWithZeroAlerts() {
        UUID runId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        priorityClient.registerPage(runId, null, new AnalysisPriorityClient.PriorityPage(
                runId, AREA_MEKNES, DATASET_ID, "V5", 0, null, List.of()));

        AlertIngestionService.IngestionResult res = ingestionService.processEvent(
                completedEvent(eventId, runId, AREA_MEKNES, 0L));
        assertThat(res.newlyCreatedAlerts()).isZero();
        assertThat(res.totalRunAlerts()).isZero();
        assertThat(inboxRepository.findById(eventId).orElseThrow().getStatus()).isEqualTo(InboxStatus.DONE);
    }

    @Test
    void failureMidPaginationCheckpointsAndRecoversCleanlyWithoutDuplicates() {
        UUID runId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID p1 = UUID.fromString("00000000-0000-4000-8000-200000000001");
        UUID p2 = UUID.fromString("00000000-0000-4000-8000-200000000002");

        priorityClient.registerPage(runId, null, new AnalysisPriorityClient.PriorityPage(
                runId, AREA_MEKNES, DATASET_ID, "V5", 1, "2024:16:" + p1,
                List.of(priorityItem(p1, 2024, 16, LocalDate.of(2024, 4, 15), -5.35, 33.84, true, "SUSTAINED_PRIORITY"))));
        priorityClient.registerPage(runId, "2024:16:" + p1, new AnalysisPriorityClient.PriorityPage(
                runId, AREA_MEKNES, DATASET_ID, "V5", 1, null,
                List.of(priorityItem(p2, 2024, 16, LocalDate.of(2024, 4, 15), -5.34, 33.85, true, "SUSTAINED_PRIORITY"))));
        // Simulate transient failure on page 2
        priorityClient.failOnceOnCursor(runId, "2024:16:" + p1);

        AnalysisCompletedEvent event = completedEvent(eventId, runId, AREA_MEKNES, 2L);
        assertThatThrownBy(() -> ingestionService.processEvent(event))
                .hasMessageContaining("Simulated downstream failure");

        // Page 1 and checkpoint cursor must be durably persisted while inbox remains PROCESSING
        InboxEntity midInbox = inboxRepository.findById(eventId).orElseThrow();
        assertThat(midInbox.getStatus()).isEqualTo(InboxStatus.PROCESSING);
        assertThat(midInbox.getCursor()).isEqualTo("2024:16:" + p1);
        assertThat(alertRepository.countByRunId(runId)).isEqualTo(1L);
        assertThat(auditRepository.count()).isEqualTo(1L);

        // Retry / restart resumes directly from checkpoint cursor -> only 1 additional fetch!
        int fetchesBeforeRetry = priorityClient.getTotalFetches();
        AlertIngestionService.IngestionResult recovered = ingestionService.processEvent(event);
        assertThat(priorityClient.getTotalFetches() - fetchesBeforeRetry).isEqualTo(1);
        assertThat(recovered.pagesProcessed()).isEqualTo(1);
        assertThat(recovered.newlyCreatedAlerts()).isEqualTo(1L);
        assertThat(recovered.totalRunAlerts()).isEqualTo(2L);
        assertThat(alertRepository.countByRunId(runId)).isEqualTo(2L);
        assertThat(auditRepository.count()).isEqualTo(2L);
        assertThat(inboxRepository.findById(eventId).orElseThrow().getStatus()).isEqualTo(InboxStatus.DONE);
    }

    @Test
    void concurrentDuplicateDeliveriesProduceExactSingleAlertSet() throws Exception {
        UUID runId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID p1 = UUID.fromString("00000000-0000-4000-8000-300000000001");
        UUID p2 = UUID.fromString("00000000-0000-4000-8000-300000000002");

        priorityClient.registerPage(runId, null, new AnalysisPriorityClient.PriorityPage(
                runId, AREA_MEKNES, DATASET_ID, "V5", 2, null,
                List.of(
                        priorityItem(p1, 2024, 16, LocalDate.of(2024, 4, 15), -5.35, 33.84, true, "SUSTAINED_PRIORITY"),
                        priorityItem(p2, 2024, 16, LocalDate.of(2024, 4, 15), -5.34, 33.85, true, "SUSTAINED_PRIORITY")
                )));

        AnalysisCompletedEvent event = completedEvent(eventId, runId, AREA_MEKNES, 2L);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<AlertIngestionService.IngestionResult>> tasks = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                tasks.add(() -> ingestionService.processEvent(event));
            }
            List<Future<AlertIngestionService.IngestionResult>> futures = pool.invokeAll(tasks);
            for (Future<AlertIngestionService.IngestionResult> f : futures) {
                assertThat(f.get().totalRunAlerts()).isEqualTo(2L);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(alertRepository.countByRunId(runId)).isEqualTo(2L);
        assertThat(auditRepository.count()).isEqualTo(2L);
    }

    @Test
    void failedAnalysisCreatesNoAlertsAndPriorityCountMismatchFailsReconciliation() {
        // 1. Failed / non-COMPLETED run -> NonCompletedAnalysisException, zero alerts
        UUID failedRunId = UUID.randomUUID();
        UUID failedEventId = UUID.randomUUID();
        priorityClient.markNonCompleted(failedRunId);

        assertThatThrownBy(() -> ingestionService.processEvent(
                completedEvent(failedEventId, failedRunId, AREA_MEKNES, 10L)))
                .isInstanceOf(AnalysisPriorityClient.NonCompletedAnalysisException.class);
        assertThat(alertRepository.countByRunId(failedRunId)).isZero();

        // 2. Priority count reconciliation mismatch -> throws ReconciliationException, inbox stays PROCESSING
        UUID mismatchRunId = UUID.randomUUID();
        UUID mismatchEventId = UUID.randomUUID();
        UUID p1 = UUID.fromString("00000000-0000-4000-8000-400000000001");
        priorityClient.registerPage(mismatchRunId, null, new AnalysisPriorityClient.PriorityPage(
                mismatchRunId, AREA_MEKNES, DATASET_ID, "V5", 1, null,
                List.of(priorityItem(p1, 2024, 16, LocalDate.of(2024, 4, 15), -5.35, 33.84, true, "SUSTAINED_PRIORITY"))));

        assertThatThrownBy(() -> ingestionService.processEvent(
                completedEvent(mismatchEventId, mismatchRunId, AREA_MEKNES, 5L)))
                .isInstanceOf(AlertIngestionService.ReconciliationException.class);
        assertThat(inboxRepository.findById(mismatchEventId).orElseThrow().getStatus()).isEqualTo(InboxStatus.PROCESSING);
    }

    @Test
    void rabbitMqDeliveryIngestionAndDlqRoutingOnFailedRun() throws Exception {
        // 1. Valid event over real isolated test RabbitMQ queue -> ingested and ACKed
        UUID runId = UUID.randomUUID();
        UUID eventId = UUID.randomUUID();
        UUID p1 = UUID.fromString("00000000-0000-4000-8000-500000000001");
        priorityClient.registerPage(runId, null, new AnalysisPriorityClient.PriorityPage(
                runId, AREA_MEKNES, DATASET_ID, "V5", 1, null,
                List.of(priorityItem(p1, 2024, 16, LocalDate.of(2024, 4, 15), -5.35, 33.84, true, "SUSTAINED_PRIORITY"))));

        String json = objectMapper.writeValueAsString(completedEvent(eventId, runId, AREA_MEKNES, 1L));
        rabbitTemplate.convertAndSend(exchangeName, routingCompleted, json);

        long deadline = System.currentTimeMillis() + 6000;
        while (System.currentTimeMillis() < deadline
                && inboxRepository.findById(eventId).map(InboxEntity::getStatus).orElse(null) != InboxStatus.DONE) {
            Thread.sleep(100);
        }
        assertThat(inboxRepository.findById(eventId).orElseThrow().getStatus()).isEqualTo(InboxStatus.DONE);
        assertThat(alertRepository.countByRunId(runId)).isEqualTo(1L);

        // 2. Non-completed run event over RabbitMQ -> rejected and routed to DLQ with 0 alerts
        UUID failedRunId = UUID.randomUUID();
        priorityClient.markNonCompleted(failedRunId);
        String failedJson = objectMapper.writeValueAsString(
                completedEvent(UUID.randomUUID(), failedRunId, AREA_MEKNES, 1L));
        rabbitTemplate.convertAndSend(exchangeName, routingCompleted, failedJson);

        Message dlqMsg = rabbitTemplate.receive(queueCompleted + ".dlq", 5000);
        assertThat(dlqMsg).isNotNull();
        assertThat(alertRepository.countByRunId(failedRunId)).isZero();
    }

    @Test
    void securityRolesAreaGrantsReviewWorkflowOptimisticLockingAndCsvExport() throws Exception {
        // Seed 3 alerts across 2 weeks via ingestion
        UUID runId = UUID.randomUUID();
        UUID p1 = UUID.fromString("00000000-0000-4000-8000-600000000001");
        UUID p2 = UUID.fromString("00000000-0000-4000-8000-600000000002");
        UUID p3 = UUID.fromString("00000000-0000-4000-8000-600000000003");
        priorityClient.registerPage(runId, null, new AnalysisPriorityClient.PriorityPage(
                runId, AREA_MEKNES, DATASET_ID, "V5", 3, null,
                List.of(
                        priorityItem(p1, 2024, 16, LocalDate.of(2024, 4, 15), -5.35, 33.84, true, "SUSTAINED_PRIORITY"),
                        priorityItem(p2, 2024, 16, LocalDate.of(2024, 4, 15), -5.34, 33.85, true, "SUSTAINED_PRIORITY"),
                        priorityItem(p3, 2024, 17, LocalDate.of(2024, 4, 22), -5.33, 33.86, true, "SUSTAINED_PRIORITY")
                )));
        ingestionService.processEvent(completedEvent(UUID.randomUUID(), runId, AREA_MEKNES, 3L));

        String agroToken = jwtFactory.userToken(USER_AGRO, List.of("AGRONOME"));
        String lecteurToken = jwtFactory.userToken(USER_LECTEUR, List.of("LECTEUR"));
        String adminToken = jwtFactory.userToken(USER_ADMIN, List.of("ADMIN"));

        // 1. Unauthenticated & invalid JWTs -> 401
        mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES)).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES)
                        .header("Authorization", "Bearer " + jwtFactory.expiredUserToken(USER_AGRO, List.of("AGRONOME"))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES)
                        .header("Authorization", "Bearer " + jwtFactory.wrongAudienceUserToken(USER_AGRO, List.of("AGRONOME"))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES)
                        .header("Authorization", "Bearer " + jwtFactory.idToken(USER_AGRO, List.of("AGRONOME"))))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES)
                        .header("Authorization", "Bearer " + jwtFactory.serviceToken("alert-service-client", "result:read")))
                .andExpect(status().isUnauthorized());

        // 2. ADMIN WITHOUT area grant CANNOT read -> 403 (no bypass!)
        mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());

        // AGRONOME without grant on AREA_FES -> 403
        mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_FES)
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isForbidden());

        // 3. Keyset pagination (limit=2 -> 2 pages, 3 distinct alerts ordered week_start DESC, id DESC)
        MvcResult p1Res = mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES + "&limit=2")
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(2))
                .andExpect(jsonPath("$.nextCursor").isNotEmpty())
                .andReturn();
        JsonNode p1Json = objectMapper.readTree(p1Res.getResponse().getContentAsString());
        String nextCursor = p1Json.get("nextCursor").asText();

        MvcResult p2Res = mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES + "&limit=2&cursor=" + nextCursor)
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.nextCursor").isEmpty())
                .andReturn();
        JsonNode p2Json = objectMapper.readTree(p2Res.getResponse().getContentAsString());

        Set<String> ids = new HashSet<>();
        p1Json.get("items").forEach(i -> ids.add(i.get("id").asText()));
        p2Json.get("items").forEach(i -> ids.add(i.get("id").asText()));
        assertThat(ids).hasSize(3);

        // Pick one Week 16 alert (from page 2 or page 1)
        UUID alertId = UUID.fromString(p2Json.get("items").get(0).get("id").asText());

        // 4. LECTEUR cannot review -> 403
        ReviewAlertRequest validConfirm = new ReviewAlertRequest(
                "CONFIRMED", LocalDate.of(2024, 4, 18), "Inspection terrain realisee.", "inspection-001", 0);
        mockMvc.perform(patch("/api/v1/alerts/" + alertId + "/review")
                        .header("Authorization", "Bearer " + lecteurToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validConfirm)))
                .andExpect(status().isForbidden());

        // 5. Business-rule validation -> 422
        // OPEN is not a valid verdict
        mockMvc.perform(patch("/api/v1/alerts/" + alertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ReviewAlertRequest("OPEN", null, "Trying open", null, 0))))
                .andExpect(status().isUnprocessableEntity());

        // CONFIRMED without inspectedAt / evidenceRef -> 422
        mockMvc.perform(patch("/api/v1/alerts/" + alertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ReviewAlertRequest("CONFIRMED", null, "No inspection evidence", null, 0))))
                .andExpect(status().isUnprocessableEntity());

        // Impossible inspection date (before alert weekStart 2024-04-15) -> 422
        mockMvc.perform(patch("/api/v1/alerts/" + alertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ReviewAlertRequest("CONFIRMED", LocalDate.of(2024, 1, 1), "Too early", "ref-1", 0))))
                .andExpect(status().isUnprocessableEntity());

        // Future inspection date -> 422
        mockMvc.perform(patch("/api/v1/alerts/" + alertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ReviewAlertRequest("CONFIRMED", LocalDate.now().plusDays(10), "Future date", "ref-2", 0))))
                .andExpect(status().isUnprocessableEntity());

        // 6. Valid review #1 (INDETERMINATE with formula-injection payload in comment to test CSV escaping!)
        ReviewAlertRequest review1 = new ReviewAlertRequest(
                "INDETERMINATE", null, "=CMD('calc') Verification en cours", null, 0);
        mockMvc.perform(patch("/api/v1/alerts/" + alertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(review1)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("INDETERMINATE"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.reviews.length()").value(1))
                .andExpect(jsonPath("$.reviews[0].reviewerId").value(USER_AGRO.toString()));

        // 7. Stale expectedRevision=0 -> 409 Conflict (optimistic locking!)
        mockMvc.perform(patch("/api/v1/alerts/" + alertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validConfirm)))
                .andExpect(status().isConflict());

        // 8. Valid review #2 (CONFIRMED with expectedRevision=1) preserves review #1 (append-only!)
        ReviewAlertRequest review2 = new ReviewAlertRequest(
                "CONFIRMED", LocalDate.of(2024, 4, 18), "=SUM(A1:A2) Inspection confirmee", "+EV-001", 1);
        mockMvc.perform(patch("/api/v1/alerts/" + alertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(review2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.reviews.length()").value(2))
                .andExpect(jsonPath("$.reviews[0].verdict").value("INDETERMINATE"))
                .andExpect(jsonPath("$.reviews[1].verdict").value("CONFIRMED"));

        // Verify append-only review & audit counts in DB (1 creation + 2 reviews = 3 audits for this alert)
        assertThat(reviewRepository.findByAlertIdOrderByCreatedAtAscIdAsc(alertId)).hasSize(2);
        assertThat(auditRepository.findByAlertIdOrderByOccurredAtAscIdAsc(alertId)).hasSize(3);

        // 9. GET /api/v1/alerts/{id} returns full detail + history
        mockMvc.perform(get("/api/v1/alerts/" + alertId)
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.reviews.length()").value(2));

        // 10. Streaming CSV export with status filter + formula-injection neutralization
        MvcResult asyncExport = mockMvc.perform(
                        get("/api/v1/alerts/export?areaId=" + AREA_MEKNES + "&status=CONFIRMED")
                                .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(request().asyncStarted())
                .andReturn();
        MvcResult csvRes = mockMvc.perform(asyncDispatch(asyncExport))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", "text/csv;charset=UTF-8"))
                .andReturn();
        String csv = csvRes.getResponse().getContentAsString();
        assertThat(csv.lines().count()).isEqualTo(2); // header + 1 CONFIRMED row
        assertThat(csv).contains("'=SUM(A1:A2) Inspection confirmee");
        assertThat(csv).contains("'+EV-001");

        // 11. Revoked permission -> 403; Auth Service unavailable -> fail closed 503
        authAccessClient.deny(USER_LECTEUR, AREA_MEKNES);
        mockMvc.perform(get("/api/v1/alerts/" + alertId)
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isForbidden());

        authAccessClient.setUnavailable(true);
        mockMvc.perform(get("/api/v1/alerts/" + alertId)
                        .header("Authorization", "Bearer " + agroToken))
                .andExpect(status().isServiceUnavailable());
    }

    @Test
    void alertStatsAggregationAndRunIdFilteringRespectAuthorization() throws Exception {
        UUID run1 = UUID.randomUUID();
        UUID run2 = UUID.randomUUID();
        UUID p1 = UUID.fromString("00000000-0000-4000-8000-700000000001");
        UUID p2 = UUID.fromString("00000000-0000-4000-8000-700000000002");
        UUID p3 = UUID.fromString("00000000-0000-4000-8000-700000000003");
        UUID p4 = UUID.fromString("00000000-0000-4000-8000-700000000004");

        // Run 1: 3 alerts (2 in week 16, 1 in week 17)
        priorityClient.registerPage(run1, null, new AnalysisPriorityClient.PriorityPage(
                run1, AREA_MEKNES, DATASET_ID, "V5", 3, null,
                List.of(
                        priorityItem(p1, 2024, 16, LocalDate.of(2024, 4, 15), -5.35, 33.84, true, "SUSTAINED_PRIORITY"),
                        priorityItem(p2, 2024, 16, LocalDate.of(2024, 4, 15), -5.34, 33.85, true, "SUSTAINED_PRIORITY"),
                        priorityItem(p3, 2024, 17, LocalDate.of(2024, 4, 22), -5.33, 33.86, true, "SUSTAINED_PRIORITY")
                )));
        ingestionService.processEvent(completedEvent(UUID.randomUUID(), run1, AREA_MEKNES, 3L));

        // Run 2: 1 alert (week 18)
        priorityClient.registerPage(run2, null, new AnalysisPriorityClient.PriorityPage(
                run2, AREA_MEKNES, DATASET_ID, "V5", 1, null,
                List.of(
                        priorityItem(p4, 2024, 18, LocalDate.of(2024, 4, 29), -5.32, 33.87, true, "SUSTAINED_PRIORITY")
                )));
        ingestionService.processEvent(completedEvent(UUID.randomUUID(), run2, AREA_MEKNES, 1L));

        String agroToken = jwtFactory.userToken(USER_AGRO, List.of("AGRONOME"));
        String lecteurToken = jwtFactory.userToken(USER_LECTEUR, List.of("LECTEUR"));
        String adminToken = jwtFactory.userToken(USER_ADMIN, List.of("ADMIN"));

        // Review two alerts from run1 -> 1 CONFIRMED, 1 REJECTED, 1 OPEN remaining in run1
        MvcResult run1List = mockMvc.perform(get("/api/v1/alerts?areaId=" + AREA_MEKNES + "&runId=" + run1)
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3))
                .andReturn();
        JsonNode run1Items = objectMapper.readTree(run1List.getResponse().getContentAsString()).get("items");
        String firstAlertId = run1Items.get(0).get("id").asText();
        String secondAlertId = run1Items.get(1).get("id").asText();

        mockMvc.perform(patch("/api/v1/alerts/" + firstAlertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ReviewAlertRequest("CONFIRMED", LocalDate.of(2024, 4, 25), "Inspection terrain validee", "ref-stats-1", 0))))
                .andExpect(status().isOk());

        mockMvc.perform(patch("/api/v1/alerts/" + secondAlertId + "/review")
                        .header("Authorization", "Bearer " + agroToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(
                                new ReviewAlertRequest("REJECTED", null, "Artefact nuageux verifie", null, 0))))
                .andExpect(status().isOk());

        // 1. Area-wide stats (run1 + run2 = 4 total: 2 OPEN, 1 CONFIRMED, 1 REJECTED, 0 INDETERMINATE)
        mockMvc.perform(get("/api/v1/alerts/stats?areaId=" + AREA_MEKNES)
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.areaId").value(AREA_MEKNES.toString()))
                .andExpect(jsonPath("$.runId").isEmpty())
                .andExpect(jsonPath("$.total").value(4))
                .andExpect(jsonPath("$.open").value(2))
                .andExpect(jsonPath("$.confirmed").value(1))
                .andExpect(jsonPath("$.rejected").value(1))
                .andExpect(jsonPath("$.indeterminate").value(0));

        // 2. Scoped to run1 (3 total: 1 OPEN, 1 CONFIRMED, 1 REJECTED)
        mockMvc.perform(get("/api/v1/alerts/stats?areaId=" + AREA_MEKNES + "&runId=" + run1)
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runId").value(run1.toString()))
                .andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.open").value(1))
                .andExpect(jsonPath("$.confirmed").value(1))
                .andExpect(jsonPath("$.rejected").value(1))
                .andExpect(jsonPath("$.indeterminate").value(0));

        // 3. Scoped to run2 (1 total: 1 OPEN)
        mockMvc.perform(get("/api/v1/alerts/stats?areaId=" + AREA_MEKNES + "&runId=" + run2)
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.runId").value(run2.toString()))
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.open").value(1));

        // 4. Scoped by date window (2024-04-15 .. 2024-04-15 -> only week 16 = 2 alerts)
        mockMvc.perform(get("/api/v1/alerts/stats?areaId=" + AREA_MEKNES + "&from=2024-04-15&to=2024-04-15")
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2));

        // 5. Invalid date range -> 400
        mockMvc.perform(get("/api/v1/alerts/stats?areaId=" + AREA_MEKNES + "&from=2024-05-01&to=2024-04-01")
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isBadRequest());

        // 6. Authorization checks: missing JWT -> 401, ADMIN without grant -> 403, Auth down -> 503
        mockMvc.perform(get("/api/v1/alerts/stats?areaId=" + AREA_MEKNES))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/alerts/stats?areaId=" + AREA_MEKNES)
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isForbidden());
        authAccessClient.setUnavailable(true);
        mockMvc.perform(get("/api/v1/alerts/stats?areaId=" + AREA_MEKNES)
                        .header("Authorization", "Bearer " + lecteurToken))
                .andExpect(status().isServiceUnavailable());
    }

    private static AnalysisCompletedEvent completedEvent(UUID eventId, UUID runId, UUID areaId, Long priorityCount) {
        return new AnalysisCompletedEvent(
                eventId, "analysis.completed.v1", "1.0", Instant.now(),
                runId.toString(), "analysis-service",
                new AnalysisCompletedEvent.Payload(runId, areaId, DATASET_ID, "V5", priorityCount)
        );
    }

    private static AnalysisPriorityClient.PriorityItem priorityItem(
            UUID pixelId, int year, int week, LocalDate ws,
            double lon, double lat, boolean evaluable, String priority
    ) {
        return new AnalysisPriorityClient.PriorityItem(
                pixelId, year, week, ws, lon, lat, evaluable,
                evaluable ? null : "INSUFFICIENT_OBSERVATIONS",
                evaluable ? 4 : null, priority
        );
    }
}
