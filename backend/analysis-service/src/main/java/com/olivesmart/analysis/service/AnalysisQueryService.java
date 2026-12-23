package com.olivesmart.analysis.service;

import com.olivesmart.analysis.dto.AnalysisGeoJsonPage;
import com.olivesmart.analysis.dto.AnalysisRunResponse;
import com.olivesmart.analysis.dto.DetectorScoreDto;
import com.olivesmart.analysis.dto.MetricDto;
import com.olivesmart.analysis.dto.PagedResponse;
import com.olivesmart.analysis.dto.PixelTimelineResponse;
import com.olivesmart.analysis.dto.PredictorValueDto;
import com.olivesmart.analysis.dto.PriorityPageResponse;
import com.olivesmart.analysis.entity.AnalysisRunEntity;
import com.olivesmart.analysis.entity.AnalysisStatus;
import com.olivesmart.analysis.entity.ModelManifestMetadataEntity;
import com.olivesmart.analysis.mapper.AnalysisMapper;
import com.olivesmart.analysis.repository.AnalysisRunRepository;
import com.olivesmart.analysis.repository.ModelManifestMetadataRepository;
import com.olivesmart.analysis.security.AreaAccessService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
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
import java.sql.Array;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class AnalysisQueryService {

    private static final int DEFAULT_PAGE_SIZE = 20;
    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_MAP_LIMIT = 1000;
    private static final int MAX_MAP_LIMIT = 2000;
    private static final int DEFAULT_PRIORITY_LIMIT = 500;
    private static final int MAX_PRIORITY_LIMIT = 2000;

    private final AnalysisRunRepository runRepository;
    private final ModelManifestMetadataRepository manifestRepository;
    private final JdbcTemplate jdbcTemplate;
    private final AreaAccessService areaAccessService;
    private final AnalysisMapper mapper;

    public AnalysisQueryService(
            AnalysisRunRepository runRepository,
            ModelManifestMetadataRepository manifestRepository,
            JdbcTemplate jdbcTemplate,
            AreaAccessService areaAccessService,
            AnalysisMapper mapper
    ) {
        this.runRepository = runRepository;
        this.manifestRepository = manifestRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.areaAccessService = areaAccessService;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public PagedResponse<AnalysisRunResponse> listAnalyses(
            int page, int size, UUID areaId, Authentication authentication
    ) {
        if (page < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "page must be >= 0");
        }
        int boundedSize = size <= 0 ? DEFAULT_PAGE_SIZE : Math.min(size, MAX_PAGE_SIZE);
        PageRequest pageable = PageRequest.of(page, boundedSize, Sort.by(Sort.Direction.DESC, "createdAt", "id"));

        Set<UUID> allowedAreas;
        if (areaId != null) {
            areaAccessService.requireAreaRead(authentication, areaId);
            allowedAreas = Set.of(areaId);
        } else {
            List<UUID> candidateAreas = runRepository.findDistinctAreaIds();
            if (candidateAreas.isEmpty()) {
                return new PagedResponse<>(List.of(), page, boundedSize, 0, 0);
            }
            allowedAreas = areaAccessService.filterAuthorizedAreasForRead(authentication, candidateAreas);
            if (allowedAreas.isEmpty()) {
                return new PagedResponse<>(List.of(), page, boundedSize, 0, 0);
            }
        }

        Page<AnalysisRunEntity> runPage = runRepository.findByAreaIdIn(allowedAreas, pageable);
        Map<UUID, String> checksums = loadManifestChecksums(runPage.getContent());
        List<AnalysisRunResponse> items = runPage.getContent().stream()
                .map(r -> mapper.toRunResponse(r, checksums.get(r.getModelManifestId())))
                .toList();
        return new PagedResponse<>(items, runPage.getNumber(), runPage.getSize(),
                runPage.getTotalElements(), runPage.getTotalPages());
    }

    @Transactional(readOnly = true)
    public AnalysisRunResponse getAnalysis(UUID runId, Authentication authentication) {
        AnalysisRunEntity run = loadRunOr404(runId);
        areaAccessService.requireAreaRead(authentication, run.getAreaId());
        String checksum = manifestRepository.findById(run.getModelManifestId())
                .map(ModelManifestMetadataEntity::getManifestChecksum)
                .orElse(null);
        return mapper.toRunResponse(run, checksum);
    }

    @Transactional(readOnly = true)
    public AnalysisGeoJsonPage getMap(
            UUID runId, int year, int week, String bbox, UUID cursor, Integer limit, Authentication authentication
    ) {
        AnalysisRunEntity run = loadCompletedRunForRead(runId, authentication);
        validateYearWeekInRun(run, year, week);
        int pageSize = normalizeLimit(limit, DEFAULT_MAP_LIMIT, MAX_MAP_LIMIT);
        double[] bounds = parseBbox(bbox);

        StringBuilder sql = new StringBuilder("""
                SELECT id, pixel_id, week_start, longitude, latitude,
                       evaluable, abstention_reason, consensus, priority
                FROM pixel_week_result
                WHERE run_id = ? AND attempt_id = ? AND year = ? AND week = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(run.getId());
        params.add(run.getActiveAttemptId());
        params.add(year);
        params.add(week);

        if (bounds != null) {
            sql.append(" AND longitude >= ? AND longitude <= ? AND latitude >= ? AND latitude <= ?");
            params.add(bounds[0]);
            params.add(bounds[2]);
            params.add(bounds[1]);
            params.add(bounds[3]);
        }
        if (cursor != null) {
            sql.append(" AND pixel_id > ?");
            params.add(cursor);
        }
        sql.append(" ORDER BY pixel_id ASC LIMIT ?");
        params.add(pageSize + 1);

        List<RawResultRow> rows = jdbcTemplate.query(sql.toString(), (rs, rowNum) -> new RawResultRow(
                rs.getObject("id", UUID.class),
                rs.getObject("pixel_id", UUID.class),
                year,
                week,
                rs.getObject("week_start", LocalDate.class),
                rs.getDouble("longitude"),
                rs.getDouble("latitude"),
                rs.getBoolean("evaluable"),
                rs.getString("abstention_reason"),
                rs.getObject("consensus") == null ? null : rs.getInt("consensus"),
                rs.getString("priority")
        ), params.toArray());

        boolean hasMore = rows.size() > pageSize;
        List<RawResultRow> pageRows = hasMore ? rows.subList(0, pageSize) : rows;
        UUID nextCursor = hasMore ? pageRows.get(pageRows.size() - 1).pixelId() : null;

        List<UUID> resultIds = pageRows.stream().map(RawResultRow::id).toList();
        Map<UUID, List<DetectorScoreDto>> scoresByResult = fetchScores(resultIds);
        Map<UUID, List<PredictorValueDto>> predsByResult = fetchPredictions(resultIds);

        List<AnalysisGeoJsonPage.Feature> features = new ArrayList<>(pageRows.size());
        for (RawResultRow r : pageRows) {
            Map<String, DetectorScoreDto> scoreMap = new LinkedHashMap<>();
            for (DetectorScoreDto s : scoresByResult.getOrDefault(r.id(), List.of())) {
                scoreMap.put(s.modelId(), s);
            }
            Map<String, PredictorValueDto> predMap = new LinkedHashMap<>();
            for (PredictorValueDto p : predsByResult.getOrDefault(r.id(), List.of())) {
                predMap.put(p.predictorId(), p);
            }
            features.add(new AnalysisGeoJsonPage.Feature(
                    "Feature",
                    r.pixelId(),
                    new AnalysisGeoJsonPage.Geometry("Point", List.of(r.longitude(), r.latitude())),
                    new AnalysisGeoJsonPage.Properties(
                            r.pixelId(),
                            r.evaluable(),
                            r.abstentionReason(),
                            r.consensus(),
                            r.priority(),
                            scoreMap,
                            predMap
                    )
            ));
        }

        return new AnalysisGeoJsonPage(
                "FeatureCollection",
                run.getId(),
                run.getDatasetVersion(),
                year,
                week,
                BatchChecksumUtil.expectedWeekStart(year, week),
                features.size(),
                nextCursor,
                features
        );
    }

    @Transactional(readOnly = true)
    public PixelTimelineResponse getPixelTimeline(UUID runId, UUID pixelId, Authentication authentication) {
        AnalysisRunEntity run = loadCompletedRunForRead(runId, authentication);

        List<RawResultRow> rows = jdbcTemplate.query("""
                SELECT id, pixel_id, year, week, week_start, longitude, latitude,
                       evaluable, abstention_reason, consensus, priority
                FROM pixel_week_result
                WHERE run_id = ? AND attempt_id = ? AND pixel_id = ?
                ORDER BY year ASC, week ASC
                """, (rs, rowNum) -> new RawResultRow(
                rs.getObject("id", UUID.class),
                rs.getObject("pixel_id", UUID.class),
                rs.getInt("year"),
                rs.getInt("week"),
                rs.getObject("week_start", LocalDate.class),
                rs.getDouble("longitude"),
                rs.getDouble("latitude"),
                rs.getBoolean("evaluable"),
                rs.getString("abstention_reason"),
                rs.getObject("consensus") == null ? null : rs.getInt("consensus"),
                rs.getString("priority")
        ), run.getId(), run.getActiveAttemptId(), pixelId);

        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No analysis results found for pixel " + pixelId);
        }

        List<UUID> resultIds = rows.stream().map(RawResultRow::id).toList();
        Map<UUID, List<DetectorScoreDto>> scoresByResult = fetchScores(resultIds);
        Map<UUID, List<PredictorValueDto>> predsByResult = fetchPredictions(resultIds);

        List<PixelTimelineResponse.PixelWeekPoint> points = rows.stream()
                .map(r -> new PixelTimelineResponse.PixelWeekPoint(
                        r.year(),
                        r.week(),
                        r.weekStart(),
                        r.longitude(),
                        r.latitude(),
                        r.evaluable(),
                        r.abstentionReason(),
                        r.consensus(),
                        r.priority(),
                        scoresByResult.getOrDefault(r.id(), List.of()),
                        predsByResult.getOrDefault(r.id(), List.of())
                ))
                .toList();

        return new PixelTimelineResponse(run.getId(), pixelId, points.size(), points);
    }

    @Transactional(readOnly = true)
    public List<MetricDto> getMetrics(UUID runId, Authentication authentication) {
        AnalysisRunEntity run = loadCompletedRunForRead(runId, authentication);
        return jdbcTemplate.query("""
                SELECT metric_name, model_id, period, split, value, sample_count
                FROM metric
                WHERE run_id = ? AND attempt_id = ?
                ORDER BY model_id ASC, period ASC, split ASC, metric_name ASC
                """, (rs, rowNum) -> new MetricDto(
                rs.getString("metric_name"),
                rs.getString("model_id"),
                rs.getString("period"),
                rs.getString("split"),
                rs.getObject("value") == null ? null : rs.getDouble("value"),
                rs.getLong("sample_count")
        ), run.getId(), run.getActiveAttemptId());
    }

    /**
     * Authorizes access and verifies COMPLETED status before starting streaming CSV output.
     */
    @Transactional(readOnly = true)
    public AnalysisRunEntity authorizeCompletedExport(UUID runId, Authentication authentication) {
        return loadCompletedRunForRead(runId, authentication);
    }

    /**
     * Streams completed pixel-week results directly from PostgreSQL using a server-side cursor
     * (fetchSize=500 inside a read-only transaction) without buffering the full run in JVM memory.
     */
    @Transactional(readOnly = true)
    public void streamExportCsv(UUID runId, UUID activeAttemptId, OutputStream out) {
        String sql = """
                SELECT pixel_id, year, week, week_start, longitude, latitude,
                       evaluable, abstention_reason, consensus, priority
                FROM pixel_week_result
                WHERE run_id = ? AND attempt_id = ?
                ORDER BY year ASC, week ASC, pixel_id ASC
                """;

        PreparedStatementCreator psc = con -> {
            PreparedStatement ps = con.prepareStatement(
                    sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY);
            ps.setFetchSize(500);
            ps.setObject(1, runId);
            ps.setObject(2, activeAttemptId);
            return ps;
        };

        try (BufferedWriter writer = new BufferedWriter(new OutputStreamWriter(out, StandardCharsets.UTF_8))) {
            writer.write("pixel_id,year,week,week_start,longitude,latitude,evaluable,abstention_reason,consensus,priority\n");
            jdbcTemplate.query(psc, rs -> {
                try {
                    writer.write(rs.getObject("pixel_id", UUID.class).toString());
                    writer.write(',');
                    writer.write(Integer.toString(rs.getInt("year")));
                    writer.write(',');
                    writer.write(Integer.toString(rs.getInt("week")));
                    writer.write(',');
                    writer.write(rs.getObject("week_start", LocalDate.class).toString());
                    writer.write(',');
                    writer.write(String.format(Locale.ROOT, "%.6f", rs.getDouble("longitude")));
                    writer.write(',');
                    writer.write(String.format(Locale.ROOT, "%.6f", rs.getDouble("latitude")));
                    writer.write(',');
                    writer.write(Boolean.toString(rs.getBoolean("evaluable")));
                    writer.write(',');
                    writer.write(csvEscape(rs.getString("abstention_reason")));
                    writer.write(',');
                    Object consensus = rs.getObject("consensus");
                    writer.write(consensus == null ? "" : consensus.toString());
                    writer.write(',');
                    writer.write(csvEscape(rs.getString("priority")));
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
     * Internal priorities endpoint for Alert Service (scope result:read).
     * Strictly exposes COMPLETED runs scoped to active_attempt_id with keyset pagination.
     */
    @Transactional(readOnly = true)
    public PriorityPageResponse getInternalPriorities(
            UUID runId, String priorityFilter, Integer year, Integer week, String cursor, Integer limit
    ) {
        AnalysisRunEntity run = loadRunOr404(runId);
        if (run.getStatus() != AnalysisStatus.COMPLETED || run.getActiveAttemptId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Analysis priorities are only available for COMPLETED runs");
        }
        int pageSize = normalizeLimit(limit, DEFAULT_PRIORITY_LIMIT, MAX_PRIORITY_LIMIT);

        StringBuilder sql = new StringBuilder("""
                SELECT pixel_id, year, week, week_start, longitude, latitude,
                       evaluable, abstention_reason, consensus, priority
                FROM pixel_week_result
                WHERE run_id = ? AND attempt_id = ?
                """);
        List<Object> params = new ArrayList<>();
        params.add(run.getId());
        params.add(run.getActiveAttemptId());

        if (priorityFilter != null && !priorityFilter.isBlank()) {
            sql.append(" AND priority = ?");
            params.add(priorityFilter.trim());
        } else {
            sql.append(" AND priority IS NOT NULL");
        }
        if (year != null) {
            sql.append(" AND year = ?");
            params.add(year);
        }
        if (week != null) {
            if (week < 1 || week > 52) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "week must be between 1 and 52");
            }
            sql.append(" AND week = ?");
            params.add(week);
        }
        if (cursor != null && !cursor.isBlank()) {
            PriorityCursor parsed = parsePriorityCursor(cursor);
            sql.append(" AND (year, week, pixel_id) > (?, ?, ?)");
            params.add(parsed.year());
            params.add(parsed.week());
            params.add(parsed.pixelId());
        }
        sql.append(" ORDER BY year ASC, week ASC, pixel_id ASC LIMIT ?");
        params.add(pageSize + 1);

        List<PriorityPageResponse.PriorityItemDto> rows = jdbcTemplate.query(sql.toString(),
                (rs, rowNum) -> new PriorityPageResponse.PriorityItemDto(
                        rs.getObject("pixel_id", UUID.class),
                        rs.getInt("year"),
                        rs.getInt("week"),
                        rs.getObject("week_start", LocalDate.class),
                        rs.getDouble("longitude"),
                        rs.getDouble("latitude"),
                        rs.getBoolean("evaluable"),
                        rs.getString("abstention_reason"),
                        rs.getObject("consensus") == null ? null : rs.getInt("consensus"),
                        rs.getString("priority")
                ), params.toArray());

        boolean hasMore = rows.size() > pageSize;
        List<PriorityPageResponse.PriorityItemDto> pageRows = hasMore ? rows.subList(0, pageSize) : rows;
        String nextCursor = null;
        if (hasMore) {
            PriorityPageResponse.PriorityItemDto last = pageRows.get(pageRows.size() - 1);
            nextCursor = last.year() + ":" + last.week() + ":" + last.pixelId();
        }

        return new PriorityPageResponse(
                run.getId(),
                run.getAreaId(),
                run.getDatasetVersion(),
                run.getModelVersion(),
                pageRows.size(),
                nextCursor,
                pageRows
        );
    }

    private AnalysisRunEntity loadRunOr404(UUID runId) {
        return runRepository.findById(runId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Analysis run not found"));
    }

    private AnalysisRunEntity loadCompletedRunForRead(UUID runId, Authentication authentication) {
        AnalysisRunEntity run = loadRunOr404(runId);
        areaAccessService.requireAreaRead(authentication, run.getAreaId());
        if (run.getStatus() != AnalysisStatus.COMPLETED || run.getActiveAttemptId() == null) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Final results are only exposed for COMPLETED analyses (current status: " + run.getStatus() + ")");
        }
        return run;
    }

    private Map<UUID, List<DetectorScoreDto>> fetchScores(List<UUID> resultIds) {
        if (resultIds.isEmpty()) return Map.of();
        Map<UUID, List<DetectorScoreDto>> byResult = new HashMap<>();
        jdbcTemplate.query(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    SELECT result_id, model_id, score, threshold, flagged
                    FROM model_score
                    WHERE result_id = ANY(?)
                    ORDER BY model_id ASC
                    """);
            Array uuidArray = con.createArrayOf("uuid", resultIds.toArray());
            ps.setArray(1, uuidArray);
            return ps;
        }, rs -> {
            UUID rid = rs.getObject("result_id", UUID.class);
            byResult.computeIfAbsent(rid, k -> new ArrayList<>()).add(new DetectorScoreDto(
                    rs.getString("model_id"),
                    rs.getObject("score") == null ? null : rs.getDouble("score"),
                    rs.getObject("threshold") == null ? null : rs.getDouble("threshold"),
                    rs.getObject("flagged") == null ? null : rs.getBoolean("flagged")
            ));
        });
        return byResult;
    }

    private Map<UUID, List<PredictorValueDto>> fetchPredictions(List<UUID> resultIds) {
        if (resultIds.isEmpty()) return Map.of();
        Map<UUID, List<PredictorValueDto>> byResult = new HashMap<>();
        jdbcTemplate.query(con -> {
            PreparedStatement ps = con.prepareStatement("""
                    SELECT result_id, predictor_id, ndvi_predicted, ndvi_observed
                    FROM prediction
                    WHERE result_id = ANY(?)
                    ORDER BY predictor_id ASC
                    """);
            Array uuidArray = con.createArrayOf("uuid", resultIds.toArray());
            ps.setArray(1, uuidArray);
            return ps;
        }, rs -> {
            UUID rid = rs.getObject("result_id", UUID.class);
            byResult.computeIfAbsent(rid, k -> new ArrayList<>()).add(new PredictorValueDto(
                    rs.getString("predictor_id"),
                    rs.getObject("ndvi_predicted") == null ? null : rs.getDouble("ndvi_predicted"),
                    rs.getObject("ndvi_observed") == null ? null : rs.getDouble("ndvi_observed")
            ));
        });
        return byResult;
    }

    private Map<UUID, String> loadManifestChecksums(List<AnalysisRunEntity> runs) {
        Set<UUID> ids = runs.stream().map(AnalysisRunEntity::getModelManifestId).collect(java.util.stream.Collectors.toSet());
        Map<UUID, String> map = new HashMap<>();
        for (ModelManifestMetadataEntity m : manifestRepository.findAllById(ids)) {
            map.put(m.getId(), m.getManifestChecksum());
        }
        return map;
    }

    private static void validateYearWeekInRun(AnalysisRunEntity run, int year, int week) {
        if (week < 1 || week > 52) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "week must be between 1 and 52");
        }
        int requested = year * 100 + week;
        int min = run.getFromYear() * 100 + run.getFromWeek();
        int max = run.getToYear() * 100 + run.getToWeek();
        if (requested < min || requested > max) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Requested year/week is outside analysis run period");
        }
    }

    private static int normalizeLimit(Integer limit, int defaultVal, int maxVal) {
        if (limit == null) return defaultVal;
        if (limit < 1 || limit > maxVal) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "limit must be between 1 and " + maxVal);
        }
        return limit;
    }

    private static double[] parseBbox(String bbox) {
        if (bbox == null || bbox.isBlank()) return null;
        String[] parts = bbox.split(",");
        if (parts.length != 4) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "bbox must be west,south,east,north");
        }
        double[] coords = new double[4];
        try {
            for (int i = 0; i < 4; i++) {
                coords[i] = Double.parseDouble(parts[i].trim());
                if (!Double.isFinite(coords[i])) {
                    throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "bbox coordinates must be finite");
                }
            }
        } catch (NumberFormatException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid numeric value in bbox");
        }
        double west = coords[0], south = coords[1], east = coords[2], north = coords[3];
        if (west < -180 || east > 180 || south < -90 || north > 90 || west >= east || south >= north) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid bbox coordinate bounds or ordering");
        }
        return coords;
    }

    private static PriorityCursor parsePriorityCursor(String cursor) {
        String[] parts = cursor.split(":");
        if (parts.length != 3) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor format");
        }
        try {
            int y = Integer.parseInt(parts[0]);
            int w = Integer.parseInt(parts[1]);
            UUID pid = UUID.fromString(parts[2]);
            if (w < 1 || w > 52) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor week");
            }
            return new PriorityCursor(y, w, pid);
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid cursor format");
        }
    }

    private static String csvEscape(String value) {
        if (value == null) return "";
        if (value.contains(",") || value.contains("\"") || value.contains("\n") || value.contains("\r")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }

    private record RawResultRow(
            UUID id, UUID pixelId, int year, int week, LocalDate weekStart,
            double longitude, double latitude, boolean evaluable,
            String abstentionReason, Integer consensus, String priority
    ) {}

    private record PriorityCursor(int year, int week, UUID pixelId) {}
}
