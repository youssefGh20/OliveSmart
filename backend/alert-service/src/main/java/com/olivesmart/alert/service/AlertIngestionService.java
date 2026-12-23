package com.olivesmart.alert.service;

import com.olivesmart.alert.client.AnalysisPriorityClient;
import com.olivesmart.alert.config.AlertProperties;
import com.olivesmart.alert.dto.AnalysisCompletedEvent;
import com.olivesmart.alert.entity.InboxEntity;
import com.olivesmart.alert.entity.InboxStatus;
import com.olivesmart.alert.repository.AlertRepository;
import com.olivesmart.alert.repository.InboxRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.PreparedStatement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Reliable, idempotent, checkpoint-recoverable alert ingestion for analysis.completed.v1.
 * - Creates OPEN PRIORITY alerts exclusively from evaluable SUSTAINED_PRIORITY results.
 * - Persists each page of newly created alerts, their ALERT_CREATED audit rows,
 *   and the inbox pagination cursor inside a single database transaction.
 * - Deduplicates duplicate deliveries, concurrent duplicate deliveries, and duplicate priority rows.
 * - Reconciles persisted distinct alert count against event priorityCount when present.
 */
@Service
public class AlertIngestionService {

    private static final Logger log = LoggerFactory.getLogger(AlertIngestionService.class);
    private static final String EXPECTED_EVENT_TYPE = "analysis.completed.v1";
    private static final String REQUIRED_PRIORITY = "SUSTAINED_PRIORITY";
    private static final String ACTION_ALERT_CREATED = "ALERT_CREATED";

    public static class MalformedEventException extends RuntimeException {
        public MalformedEventException(String message) { super(message); }
    }

    public static class ReconciliationException extends RuntimeException {
        public ReconciliationException(String message) { super(message); }
    }

    public record IngestionResult(
            UUID eventId,
            UUID runId,
            boolean alreadyCompleted,
            int pagesProcessed,
            long newlyCreatedAlerts,
            long totalRunAlerts
    ) {}

    private final AnalysisPriorityClient priorityClient;
    private final InboxRepository inboxRepository;
    private final AlertRepository alertRepository;
    private final JdbcTemplate jdbcTemplate;
    private final AlertProperties properties;
    private final TransactionTemplate tx;
    private final ConcurrentHashMap<UUID, ReentrantLock> eventLocks = new ConcurrentHashMap<>();

    public AlertIngestionService(
            AnalysisPriorityClient priorityClient,
            InboxRepository inboxRepository,
            AlertRepository alertRepository,
            JdbcTemplate jdbcTemplate,
            AlertProperties properties,
            PlatformTransactionManager transactionManager
    ) {
        this.priorityClient = priorityClient;
        this.inboxRepository = inboxRepository;
        this.alertRepository = alertRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.properties = properties;
        this.tx = new TransactionTemplate(transactionManager);
    }

    public IngestionResult processEvent(AnalysisCompletedEvent event) {
        validateEvent(event);
        UUID eventId = event.eventId();
        UUID runId = event.payload().runId();
        UUID areaId = event.payload().areaId();

        ReentrantLock lock = eventLocks.computeIfAbsent(eventId, k -> new ReentrantLock());
        lock.lock();
        try {
            InboxEntity inbox = tx.execute(status -> findOrCreateInbox(eventId, runId));
            if (inbox == null) {
                throw new IllegalStateException("Failed to initialize inbox row for event " + eventId);
            }
            if (inbox.getStatus() == InboxStatus.DONE) {
                long existingTotal = alertRepository.countByRunId(runId);
                log.info("Ignoring already completed analysis.completed.v1 event={} run={}", eventId, runId);
                return new IngestionResult(eventId, runId, true, 0, 0L, existingTotal);
            }

            String cursor = inbox.getCursor();
            int pageSize = properties.priorityPageSize() > 0 ? properties.priorityPageSize() : 500;
            int pagesProcessed = 0;
            long newlyCreatedTotal = 0L;

            while (true) {
                AnalysisPriorityClient.PriorityPage page = priorityClient.fetchPriorities(runId, cursor, pageSize);
                if (page.areaId() != null && !page.areaId().equals(areaId)) {
                    throw new MalformedEventException(
                            "Area mismatch between event (" + areaId + ") and Analysis Service (" + page.areaId() + ")");
                }

                List<AnalysisPriorityClient.PriorityItem> eligible = filterSustainedPriorities(page.items());
                String nextCursor = (page.nextCursor() != null && !page.nextCursor().isBlank())
                        ? page.nextCursor() : null;

                Long createdOnPage = tx.execute(status ->
                        persistPageAndCheckpoint(eventId, runId, areaId, eligible, nextCursor));
                newlyCreatedTotal += (createdOnPage != null ? createdOnPage : 0L);
                pagesProcessed++;

                if (nextCursor == null) {
                    break;
                }
                cursor = nextCursor;
            }

            Long finalTotal = tx.execute(status ->
                    reconcileAndCompleteInbox(eventId, runId, event.payload().priorityCount()));

            long persisted = finalTotal != null ? finalTotal : 0L;
            log.info("Completed alert ingestion event={} run={} pages={} newlyCreated={} totalRunAlerts={}",
                    eventId, runId, pagesProcessed, newlyCreatedTotal, persisted);

            return new IngestionResult(eventId, runId, false, pagesProcessed, newlyCreatedTotal, persisted);
        } finally {
            lock.unlock();
            if (!lock.hasQueuedThreads()) {
                eventLocks.remove(eventId, lock);
            }
        }
    }

    private void validateEvent(AnalysisCompletedEvent event) {
        if (event == null || event.eventId() == null) {
            throw new MalformedEventException("Missing eventId");
        }
        if (!EXPECTED_EVENT_TYPE.equals(event.eventType())) {
            throw new MalformedEventException("Unexpected eventType: " + event.eventType());
        }
        if (event.payload() == null || event.payload().runId() == null || event.payload().areaId() == null) {
            throw new MalformedEventException("Missing required payload fields (runId, areaId)");
        }
        if (event.payload().priorityCount() != null && event.payload().priorityCount() < 0) {
            throw new MalformedEventException("priorityCount cannot be negative");
        }
    }

    private InboxEntity findOrCreateInbox(UUID eventId, UUID runId) {
        jdbcTemplate.update("""
                INSERT INTO inbox (event_id, run_id, status)
                VALUES (?, ?, 'PROCESSING')
                ON CONFLICT (event_id) DO NOTHING
                """, eventId, runId);
        return inboxRepository.findById(eventId)
                .orElseThrow(() -> new IllegalStateException("Inbox row disappeared for event " + eventId));
    }

    private static List<AnalysisPriorityClient.PriorityItem> filterSustainedPriorities(
            List<AnalysisPriorityClient.PriorityItem> items
    ) {
        if (items == null || items.isEmpty()) return List.of();
        List<AnalysisPriorityClient.PriorityItem> result = new ArrayList<>(items.size());
        for (AnalysisPriorityClient.PriorityItem item : items) {
            if (item == null || item.pixelId() == null || item.weekStart() == null) continue;
            // Strictly require evaluable=true AND SUSTAINED_PRIORITY (never abstentions or ordinary consensus)
            if (item.evaluable() && REQUIRED_PRIORITY.equals(item.priority())) {
                result.add(item);
            }
        }
        return result;
    }

    /**
     * Inserts newly discovered alerts idempotently via PostgreSQL ON CONFLICT DO NOTHING RETURNING id,
     * writes ALERT_CREATED audit rows ONLY for truly newly inserted alerts, and advances inbox.cursor
     * atomically in the same transaction.
     */
    private long persistPageAndCheckpoint(
            UUID eventId,
            UUID runId,
            UUID areaId,
            List<AnalysisPriorityClient.PriorityItem> items,
            String nextCursor
    ) {
        List<UUID> newlyInsertedIds = insertAlertsIdempotently(runId, areaId, items);
        if (!newlyInsertedIds.isEmpty()) {
            insertCreationAuditBatch(newlyInsertedIds);
        }
        jdbcTemplate.update(
                "UPDATE inbox SET cursor = ? WHERE event_id = ?",
                nextCursor, eventId);
        return newlyInsertedIds.size();
    }

    private List<UUID> insertAlertsIdempotently(
            UUID runId, UUID areaId, List<AnalysisPriorityClient.PriorityItem> items
    ) {
        if (items.isEmpty()) return List.of();

        StringBuilder sql = new StringBuilder("""
                INSERT INTO alert
                    (id, run_id, area_id, pixel_id, week_start, longitude, latitude, severity, status, revision)
                VALUES
                """);
        List<Object> params = new ArrayList<>(items.size() * 7);
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) sql.append(',');
            sql.append(" (?, ?, ?, ?, ?, ?, ?, 'PRIORITY', 'OPEN', 0)");
            AnalysisPriorityClient.PriorityItem item = items.get(i);
            params.add(UUID.randomUUID());
            params.add(runId);
            params.add(areaId);
            params.add(item.pixelId());
            params.add(item.weekStart());
            params.add(item.longitude());
            params.add(item.latitude());
        }
        sql.append(" ON CONFLICT (run_id, pixel_id, week_start) DO NOTHING RETURNING id");

        return jdbcTemplate.query(
                sql.toString(),
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                params.toArray()
        );
    }

    private void insertCreationAuditBatch(List<UUID> alertIds) {
        jdbcTemplate.batchUpdate("""
                INSERT INTO alert_audit (id, alert_id, actor_id, action)
                VALUES (?, ?, NULL, ?)
                """,
                alertIds, 500, (PreparedStatement ps, UUID alertId) -> {
                    ps.setObject(1, UUID.randomUUID());
                    ps.setObject(2, alertId);
                    ps.setString(3, ACTION_ALERT_CREATED);
                });
    }

    private long reconcileAndCompleteInbox(UUID eventId, UUID runId, Long expectedPriorityCount) {
        long persistedCount = alertRepository.countByRunId(runId);
        if (expectedPriorityCount != null && persistedCount != expectedPriorityCount) {
            throw new ReconciliationException(
                    "Priority count reconciliation failed for run " + runId
                            + ": event reported " + expectedPriorityCount
                            + " sustained priorities, but persisted distinct alerts = " + persistedCount);
        }
        if (expectedPriorityCount == null) {
            log.info("Event {} did not include priorityCount; finalized run {} with {} persisted alerts",
                    eventId, runId, persistedCount);
        }
        jdbcTemplate.update(
                "UPDATE inbox SET status = 'DONE', cursor = NULL WHERE event_id = ?",
                eventId);
        return persistedCount;
    }
}
