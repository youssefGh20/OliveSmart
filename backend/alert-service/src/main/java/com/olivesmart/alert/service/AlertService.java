package com.olivesmart.alert.service;

import com.olivesmart.alert.dto.AlertDetailDto;
import com.olivesmart.alert.dto.AlertPageResponse;
import com.olivesmart.alert.dto.AlertStatsDto;
import com.olivesmart.alert.dto.AlertSummaryDto;
import com.olivesmart.alert.dto.ReviewAlertRequest;
import com.olivesmart.alert.entity.AlertAuditEntity;
import com.olivesmart.alert.entity.AlertEntity;
import com.olivesmart.alert.entity.AlertReviewEntity;
import com.olivesmart.alert.entity.AlertStatus;
import com.olivesmart.alert.entity.ReviewVerdict;
import com.olivesmart.alert.mapper.AlertMapper;
import com.olivesmart.alert.repository.AlertAuditRepository;
import com.olivesmart.alert.repository.AlertRepository;
import com.olivesmart.alert.repository.AlertReviewRepository;
import com.olivesmart.alert.security.AreaAccessService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.PreparedStatementCreator;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

@Service
public class AlertService {

    private static final int DEFAULT_LIST_LIMIT = 50;
    private static final int MAX_LIST_LIMIT = 200;
    private static final int MIN_COMMENT_LENGTH = 3;

    private final AlertRepository alertRepository;
    private final AlertReviewRepository reviewRepository;
    private final AlertAuditRepository auditRepository;
    private final JdbcTemplate jdbcTemplate;
    private final AreaAccessService areaAccessService;
    private final AlertMapper mapper;

    public AlertService(
            AlertRepository alertRepository,
            AlertReviewRepository reviewRepository,
            AlertAuditRepository auditRepository,
            JdbcTemplate jdbcTemplate,
            AreaAccessService areaAccessService,
            AlertMapper mapper
    ) {
        this.alertRepository = alertRepository;
        this.reviewRepository = reviewRepository;
        this.auditRepository = auditRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.areaAccessService = areaAccessService;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public AlertPageResponse listAlerts(
            UUID areaId,
            UUID runId,
            String statusFilter,
            LocalDate from,
            LocalDate to,
            String cursor,
            Integer limit,
            Authentication authentication
    ) {
        if (areaId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "areaId is required");
        }
        validateDateRange(from, to);
        AlertStatus parsedStatus = parseOptionalStatus(statusFilter);
        int pageSize = normalizeLimit(limit);
        AlertCursor parsedCursor = parseOptionalCursor(cursor);

        // Enforce live study-area permission via Auth Service
        areaAccessService.requireAreaRead(authentication, areaId);

        StringBuilder sql = new StringBuilder("""
                SELECT id, run_id, area_id, pixel_id, week_start, longitude, latitude,
                       severity, status, revision, created_at
                FROM alert
                WHERE area_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(areaId);

        if (runId != null) {
            sql.append(" AND run_id = ?");
            params.add(runId);
        }
        if (parsedStatus != null) {
            sql.append(" AND status = ?");
            params.add(parsedStatus.name());
        }
        if (from != null) {
            sql.append(" AND week_start >= ?");
            params.add(from);
        }
        if (to != null) {
            sql.append(" AND week_start <= ?");
            params.add(to);
        }
        if (parsedCursor != null) {
            sql.append(" AND (week_start, id) < (?, ?)");
            params.add(parsedCursor.weekStart());
            params.add(parsedCursor.id());
        }
        sql.append(" ORDER BY week_start DESC, id DESC LIMIT ?");
        params.add(pageSize + 1);

        List<AlertSummaryDto> rows = jdbcTemplate.query(sql.toString(), (rs, rowNum) -> {
            OffsetDateTime odt = rs.getObject("created_at", OffsetDateTime.class);
            return new AlertSummaryDto(
                    rs.getObject("id", UUID.class),
                    rs.getObject("run_id", UUID.class),
                    rs.getObject("area_id", UUID.class),
                    rs.getObject("pixel_id", UUID.class),
                    rs.getObject("week_start", LocalDate.class),
                    rs.getDouble("longitude"),
                    rs.getDouble("latitude"),
                    rs.getString("severity"),
                    rs.getString("status"),
                    rs.getInt("revision"),
                    odt != null ? odt.toInstant() : Instant.now()
            );
        }, params.toArray());

        boolean hasMore = rows.size() > pageSize;
        List<AlertSummaryDto> pageItems = hasMore ? rows.subList(0, pageSize) : rows;
        String nextCursor = null;
        if (hasMore) {
            AlertSummaryDto last = pageItems.get(pageItems.size() - 1);
            nextCursor = last.weekStart() + ":" + last.id();
        }
        return new AlertPageResponse(pageItems, pageItems.size(), nextCursor);
    }

    /**
     * Aggregates alert counts grouped by status directly in PostgreSQL without fetching rows into memory.
     */
    @Transactional(readOnly = true)
    public AlertStatsDto getAlertStats(
            UUID areaId,
            UUID runId,
            LocalDate from,
            LocalDate to,
            Authentication authentication
    ) {
        if (areaId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "areaId is required");
        }
        validateDateRange(from, to);

        // Enforce identical live study-area authorization as listAlerts
        areaAccessService.requireAreaRead(authentication, areaId);

        StringBuilder sql = new StringBuilder("""
                SELECT status, COUNT(*) AS alert_count
                FROM alert
                WHERE area_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(areaId);

        if (runId != null) {
            sql.append(" AND run_id = ?");
            params.add(runId);
        }
        if (from != null) {
            sql.append(" AND week_start >= ?");
            params.add(from);
        }
        if (to != null) {
            sql.append(" AND week_start <= ?");
            params.add(to);
        }
        sql.append(" GROUP BY status");

        Map<AlertStatus, Long> counts = new EnumMap<>(AlertStatus.class);
        for (AlertStatus st : AlertStatus.values()) {
            counts.put(st, 0L);
        }

        jdbcTemplate.query(sql.toString(), rs -> {
            String rawStatus = rs.getString("status");
            long count = rs.getLong("alert_count");
            if (rawStatus != null) {
                try {
                    counts.put(AlertStatus.valueOf(rawStatus.trim().toUpperCase(Locale.ROOT)), count);
                } catch (IllegalArgumentException ignored) {
                    // Ignore unknown statuses if schema evolves
                }
            }
        }, params.toArray());

        long open = counts.get(AlertStatus.OPEN);
        long confirmed = counts.get(AlertStatus.CONFIRMED);
        long rejected = counts.get(AlertStatus.REJECTED);
        long indeterminate = counts.get(AlertStatus.INDETERMINATE);
        long total = open + confirmed + rejected + indeterminate;

        return new AlertStatsDto(areaId, runId, from, to, total, open, confirmed, rejected, indeterminate);
    }

    @Transactional(readOnly = true)
    public AlertDetailDto getAlertDetail(UUID alertId, Authentication authentication) {
        AlertEntity alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert not found"));
        // Authorize against the alert's TRUE study area in DB
        areaAccessService.requireAreaRead(authentication, alert.getAreaId());
        List<AlertReviewEntity> reviews = reviewRepository.findByAlertIdOrderByCreatedAtAscIdAsc(alertId);
        return mapper.toDetail(alert, reviews);
    }

    @Transactional
    public AlertDetailDto reviewAlert(UUID alertId, ReviewAlertRequest request, Authentication authentication) {
        AlertEntity alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Alert not found"));

        // Derive reviewer identity exclusively from validated JWT + verify AGRONOME & area grant
        UUID reviewerId = areaAccessService.requireAreaReview(authentication, alert.getAreaId());

        // Business-rule validation (HTTP 422 Unprocessable Entity)
        ReviewVerdict verdict = parseAndValidateVerdict(request.verdict());
        String comment = request.comment() == null ? "" : request.comment().trim();
        if (comment.length() < MIN_COMMENT_LENGTH) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "A meaningful comment of at least " + MIN_COMMENT_LENGTH + " characters is required");
        }
        String evidenceRef = request.evidenceRef() == null || request.evidenceRef().isBlank()
                ? null : request.evidenceRef().trim();
        LocalDate inspectedAt = request.inspectedAt();

        if (verdict == ReviewVerdict.CONFIRMED) {
            if (inspectedAt == null || evidenceRef == null) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "CONFIRMED verdict requires both inspectedAt and evidenceRef documenting a field inspection");
            }
        }
        if (inspectedAt != null) {
            LocalDate today = LocalDate.now();
            if (inspectedAt.isAfter(today)) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "inspectedAt cannot be in the future");
            }
            if (inspectedAt.isBefore(alert.getWeekStart())) {
                throw new ResponseStatusException(
                        HttpStatus.UNPROCESSABLE_ENTITY,
                        "inspectedAt cannot precede the alert weekStart (" + alert.getWeekStart() + ")");
            }
        }

        // Optimistic locking check against expectedRevision -> HTTP 409 Conflict
        if (alert.getRevision() != request.expectedRevision()) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Revision conflict: expected " + request.expectedRevision()
                            + " but current revision is " + alert.getRevision());
        }

        // Atomic conditional UPDATE enforcing optimistic lock even under concurrent requests
        AlertStatus nextStatus = verdict.toAlertStatus();
        int updated = jdbcTemplate.update("""
                UPDATE alert
                SET status = ?, revision = revision + 1
                WHERE id = ? AND revision = ?
                """, nextStatus.name(), alertId, request.expectedRevision());
        if (updated != 1) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Alert was modified concurrently; refresh and retry with current revision");
        }

        // Append immutable review and audit records inside the same transaction
        AlertReviewEntity review = new AlertReviewEntity(
                alertId, reviewerId, verdict, inspectedAt, comment, evidenceRef);
        reviewRepository.save(review);

        AlertAuditEntity audit = new AlertAuditEntity(
                alertId, reviewerId, "ALERT_REVIEWED_" + verdict.name());
        auditRepository.save(audit);

        int newRevision = request.expectedRevision() + 1;
        List<AlertReviewEntity> history = reviewRepository.findByAlertIdOrderByCreatedAtAscIdAsc(alertId);
        return new AlertDetailDto(
                alert.getId(),
                alert.getRunId(),
                alert.getAreaId(),
                alert.getPixelId(),
                alert.getWeekStart(),
                alert.getLongitude(),
                alert.getLatitude(),
                alert.getSeverity().name(),
                nextStatus.name(),
                newRevision,
                alert.getCreatedAt(),
                history.stream().map(mapper::toReviewDto).toList()
        );
    }

    /**
     * Authorizes CSV export and validates filter parameters BEFORE committing HTTP 200 streaming headers.
     */
    public ExportSpec authorizeExport(
            UUID areaId,
            UUID runId,
            String statusFilter,
            LocalDate from,
            LocalDate to,
            Authentication authentication
    ) {
        if (areaId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "areaId is required");
        }
        validateDateRange(from, to);
        AlertStatus parsedStatus = parseOptionalStatus(statusFilter);
        areaAccessService.requireAreaRead(authentication, areaId);
        return new ExportSpec(areaId, runId, parsedStatus, from, to);
    }

    /**
     * Streams filtered alerts directly from PostgreSQL using a forward-only cursor (fetchSize=500)
     * with CSV formula-injection protection.
     */
    @Transactional(readOnly = true)
    public void streamExportCsv(ExportSpec spec, OutputStream out) {
        StringBuilder sql = new StringBuilder("""
                SELECT a.id, a.run_id, a.area_id, a.pixel_id, a.week_start,
                       a.longitude, a.latitude, a.severity, a.status, a.revision, a.created_at,
                       lr.comment AS latest_comment, lr.evidence_ref AS latest_evidence_ref
                FROM alert a
                LEFT JOIN LATERAL (
                    SELECT r.comment, r.evidence_ref
                    FROM alert_review r
                    WHERE r.alert_id = a.id
                    ORDER BY r.created_at DESC, r.id DESC
                    LIMIT 1
                ) lr ON TRUE
                WHERE a.area_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(spec.areaId());

        if (spec.runId() != null) {
            sql.append(" AND a.run_id = ?");
            params.add(spec.runId());
        }
        if (spec.status() != null) {
            sql.append(" AND a.status = ?");
            params.add(spec.status().name());
        }
        if (spec.from() != null) {
            sql.append(" AND a.week_start >= ?");
            params.add(spec.from());
        }
        if (spec.to() != null) {
            sql.append(" AND a.week_start <= ?");
            params.add(spec.to());
        }
        sql.append(" ORDER BY a.week_start DESC, a.id DESC");

        PreparedStatementCreator psc = con -> {
            PreparedStatement ps = con.prepareStatement(
                    sql.toString(), ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            ps.setFetchSize(500);
            for (int i = 0; i < params.size(); i++) {
                ps.setObject(i + 1, params.get(i));
            }
            return ps;
        };

        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))) {
            writer.write("id,run_id,area_id,pixel_id,week_start,longitude,latitude,severity,status,revision,created_at,latest_comment,latest_evidence_ref\n");
            jdbcTemplate.query(psc, rs -> {
                try {
                    OffsetDateTime created = rs.getObject("created_at", OffsetDateTime.class);
                    writer.write(rs.getObject("id", UUID.class).toString());
                    writer.write(',');
                    writer.write(rs.getObject("run_id", UUID.class).toString());
                    writer.write(',');
                    writer.write(rs.getObject("area_id", UUID.class).toString());
                    writer.write(',');
                    writer.write(rs.getObject("pixel_id", UUID.class).toString());
                    writer.write(',');
                    writer.write(rs.getObject("week_start", LocalDate.class).toString());
                    writer.write(',');
                    writer.write(String.format(Locale.ROOT, "%.6f", rs.getDouble("longitude")));
                    writer.write(',');
                    writer.write(String.format(Locale.ROOT, "%.6f", rs.getDouble("latitude")));
                    writer.write(',');
                    writer.write(safeCsvText(rs.getString("severity")));
                    writer.write(',');
                    writer.write(safeCsvText(rs.getString("status")));
                    writer.write(',');
                    writer.write(Integer.toString(rs.getInt("revision")));
                    writer.write(',');
                    writer.write(created != null ? created.toInstant().toString() : "");
                    writer.write(',');
                    writer.write(safeCsvText(rs.getString("latest_comment")));
                    writer.write(',');
                    writer.write(safeCsvText(rs.getString("latest_evidence_ref")));
                    writer.write('\n');
                } catch (IOException ex) {
                    throw new java.io.UncheckedIOException(ex);
                }
            });
            writer.flush();
        } catch (IOException ex) {
            throw new java.io.UncheckedIOException(ex);
        }
    }

    /**
     * Neutralizes spreadsheet formula injection (=, +, -, @, tab, CR) before RFC 4180 CSV escaping.
     */
    public static String safeCsvText(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String value = raw;
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r') {
            value = "'" + value;
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private static ReviewVerdict parseAndValidateVerdict(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "verdict is required");
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if ("OPEN".equals(norm)) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY, "OPEN is an initial status and not a valid review verdict");
        }
        try {
            return ReviewVerdict.valueOf(norm);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.UNPROCESSABLE_ENTITY,
                    "Unsupported verdict '" + raw + "'. Accepted values: CONFIRMED, REJECTED, INDETERMINATE");
        }
    }

    private static AlertStatus parseOptionalStatus(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return AlertStatus.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid status filter '" + raw + "'. Accepted values: OPEN, CONFIRMED, REJECTED, INDETERMINATE");
        }
    }

    private static void validateDateRange(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "from date must be <= to date");
        }
    }

    private static int normalizeLimit(Integer limit) {
        if (limit == null) return DEFAULT_LIST_LIMIT;
        if (limit < 1 || limit > MAX_LIST_LIMIT) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit must be between 1 and " + MAX_LIST_LIMIT);
        }
        return limit;
    }

    private static AlertCursor parseOptionalCursor(String cursor) {
        if (cursor == null || cursor.isBlank()) return null;
        String[] parts = cursor.split(":");
        if (parts.length != 2) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor format");
        }
        try {
            return new AlertCursor(LocalDate.parse(parts[0]), UUID.fromString(parts[1]));
        } catch (Exception ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor format");
        }
    }

    public record ExportSpec(UUID areaId, UUID runId, AlertStatus status, LocalDate from, LocalDate to) {}
    private record AlertCursor(LocalDate weekStart, UUID id) {}
}
