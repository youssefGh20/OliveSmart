package com.olivesmart.observation.service;

import com.olivesmart.observation.dto.InternalDatasetMetadataDto;
import com.olivesmart.observation.dto.InternalObservationPageDto;
import com.olivesmart.observation.dto.InternalObservationRecordDto;
import com.olivesmart.observation.dto.InternalWeatherResponseDto;
import com.olivesmart.observation.dto.WeatherDailyDto;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Read-only internal dataset, paginated observation, and weather queries for the future
 * Analysis and ML microservices. Enforces READY-only snapshots, keyset pagination ordered by
 * (pixel_id, year, week), masked invalid indices via observation_ml, and non-ISO week calendar.
 */
@Service
public class InternalDatasetService {

    public static final int DEFAULT_OBS_LIMIT = 1000;
    public static final int MAX_OBS_LIMIT = 5000;
    private static final int WEEKS_PER_YEAR = 52;

    private final JdbcTemplate jdbc;

    public InternalDatasetService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record DatasetRecord(
            UUID id,
            UUID areaId,
            String status,
            Integer fromYear,
            Integer toYear,
            long pixels,
            long rows,
            long validRows,
            String sha256,
            UUID parentDatasetVersionId,
            String weatherSha256,
            Instant createdAt,
            Instant readyAt
    ) {
        UUID observationSourceId() {
            return parentDatasetVersionId != null ? parentDatasetVersionId : id;
        }
    }

    public InternalDatasetMetadataDto getDatasetMetadata(UUID datasetId) {
        DatasetRecord d = requireReady(datasetId);
        UUID obsSourceId = d.observationSourceId();

        List<Integer> availableYears = jdbc.query(
                "SELECT DISTINCT year FROM observation WHERE dataset_version_id = ? ORDER BY year ASC",
                (rs, rowNum) -> rs.getInt("year"),
                obsSourceId
        );

        var weatherSummary = queryWeatherSummary(d.id(), d.weatherSha256());

        return new InternalDatasetMetadataDto(
                d.id(),
                d.areaId(),
                d.status(),
                d.fromYear(),
                d.toYear(),
                List.copyOf(availableYears),
                d.pixels(),
                d.rows(),
                d.validRows(),
                d.rows() - d.validRows(),
                d.sha256(),
                d.parentDatasetVersionId(),
                weatherSummary,
                d.createdAt(),
                d.readyAt()
        );
    }

    public InternalObservationPageDto getObservations(
            UUID datasetId,
            Integer requestedFromYear,
            Integer requestedToYear,
            UUID cursorPixelId,
            Integer cursorYear,
            Integer cursorWeek,
            int limit
    ) {
        if (limit < 1 || limit > MAX_OBS_LIMIT) {
            throw badRequest("Limit must be between 1 and " + MAX_OBS_LIMIT);
        }

        boolean hasAnyCursor = cursorPixelId != null || cursorYear != null || cursorWeek != null;
        boolean hasAllCursor = cursorPixelId != null && cursorYear != null && cursorWeek != null;
        if (hasAnyCursor && !hasAllCursor) {
            throw badRequest("cursorPixelId, cursorYear and cursorWeek must all be provided together");
        }
        if (hasAllCursor && (cursorWeek < 1 || cursorWeek > WEEKS_PER_YEAR)) {
            throw badRequest("cursorWeek must be between 1 and 52");
        }

        DatasetRecord d = requireReady(datasetId);
        int fromYear = requestedFromYear != null ? requestedFromYear : d.fromYear();
        int toYear = requestedToYear != null ? requestedToYear : d.toYear();

        if (fromYear > toYear || fromYear < d.fromYear() || toYear > d.toYear()) {
            throw badRequest("Requested year range is outside the selected dataset period");
        }

        UUID obsSourceId = d.observationSourceId();

        // Reads exclusively from observation_ml so invalid observations keep valid=false with NULL indices.
        // Ordered by (pixel_id, year, week) to walk observation_pkey with stable keyset pagination.
        StringBuilder sql = new StringBuilder("""
            SELECT pixel_id, source_pixel_id, longitude, latitude, altitude_m,
                   year, week, week_start, scene_date,
                   ndvi, ndre, ndwi, savi,
                   qa_scl, qa_valid, scene_cloud, valid
            FROM observation_ml
            WHERE dataset_version_id = ?
              AND year BETWEEN ? AND ?
            """);

        List<Object> params = new ArrayList<>();
        params.add(obsSourceId);
        params.add(fromYear);
        params.add(toYear);

        if (hasAllCursor) {
            // Redundant lower bound lets PostgreSQL push pixel_id >= cursor into index scans.
            sql.append(" AND pixel_id >= ? AND (pixel_id, year, week) > (?, ?, ?) ");
            params.add(cursorPixelId);
            params.add(cursorPixelId);
            params.add(cursorYear);
            params.add(cursorWeek);
        }

        sql.append(" ORDER BY pixel_id ASC, year ASC, week ASC LIMIT ? ");
        params.add(limit + 1);

        List<InternalObservationRecordDto> rows = jdbc.query(
                sql.toString(),
                (rs, rowNum) -> new InternalObservationRecordDto(
                        rs.getObject("pixel_id", UUID.class),
                        rs.getString("source_pixel_id"),
                        rs.getDouble("longitude"),
                        rs.getDouble("latitude"),
                        rs.getObject("altitude_m", Float.class),
                        rs.getInt("year"),
                        rs.getInt("week"),
                        rs.getObject("week_start", LocalDate.class),
                        rs.getObject("scene_date", LocalDate.class),
                        rs.getObject("ndvi", Float.class),
                        rs.getObject("ndre", Float.class),
                        rs.getObject("ndwi", Float.class),
                        rs.getObject("savi", Float.class),
                        rs.getObject("qa_scl", Short.class),
                        rs.getObject("qa_valid", Short.class),
                        rs.getObject("scene_cloud", Float.class),
                        rs.getBoolean("valid")
                ),
                params.toArray()
        );

        InternalObservationPageDto.ObservationCursor nextCursor = null;
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            InternalObservationRecordDto last = rows.getLast();
            nextCursor = new InternalObservationPageDto.ObservationCursor(
                    last.pixelId(), last.year(), last.week());
        }

        return new InternalObservationPageDto(
                d.id(),
                fromYear,
                toYear,
                rows.size(),
                nextCursor,
                List.copyOf(rows)
        );
    }

    public InternalWeatherResponseDto getWeather(UUID datasetId, LocalDate fromDate, LocalDate toDate) {
        if (fromDate != null && toDate != null && fromDate.isAfter(toDate)) {
            throw badRequest("fromDate must not be after toDate");
        }
        DatasetRecord d = requireReady(datasetId);

        StringBuilder sql = new StringBuilder("""
            SELECT date, temperature_2m_mean, temperature_2m_max, precipitation_sum,
                   et0_fao_evapotranspiration, source, available_at
            FROM weather_daily
            WHERE dataset_version_id = ?
            """);
        List<Object> params = new ArrayList<>();
        params.add(d.id());

        if (fromDate != null) {
            sql.append(" AND date >= ? ");
            params.add(fromDate);
        }
        if (toDate != null) {
            sql.append(" AND date <= ? ");
            params.add(toDate);
        }
        sql.append(" ORDER BY date ASC ");

        List<WeatherDailyDto> items = jdbc.query(
                sql.toString(),
                (rs, rowNum) -> {
                    OffsetDateTime odt = rs.getObject("available_at", OffsetDateTime.class);
                    return new WeatherDailyDto(
                            rs.getObject("date", LocalDate.class),
                            rs.getObject("temperature_2m_mean", Float.class),
                            rs.getObject("temperature_2m_max", Float.class),
                            rs.getObject("precipitation_sum", Float.class),
                            rs.getObject("et0_fao_evapotranspiration", Float.class),
                            rs.getString("source"),
                            odt == null ? null : odt.toInstant()
                    );
                },
                params.toArray()
        );

        LocalDate actualFrom = items.isEmpty() ? null : items.getFirst().date();
        LocalDate actualTo = items.isEmpty() ? null : items.getLast().date();

        return new InternalWeatherResponseDto(
                d.id(),
                d.areaId(),
                !items.isEmpty(),
                items.size(),
                actualFrom,
                actualTo,
                List.copyOf(items)
        );
    }

    private InternalDatasetMetadataDto.WeatherAvailability queryWeatherSummary(
            UUID datasetId, String weatherSha256
    ) {
        List<Object[]> stats = jdbc.query("""
            SELECT count(*) AS days, min(date) AS min_date, max(date) AS max_date
            FROM weather_daily
            WHERE dataset_version_id = ?
            """,
            (rs, rowNum) -> new Object[]{
                    rs.getLong("days"),
                    rs.getObject("min_date", LocalDate.class),
                    rs.getObject("max_date", LocalDate.class)
            },
            datasetId
        );

        long days = 0;
        LocalDate minDate = null;
        LocalDate maxDate = null;
        if (!stats.isEmpty()) {
            days = (Long) stats.getFirst()[0];
            minDate = (LocalDate) stats.getFirst()[1];
            maxDate = (LocalDate) stats.getFirst()[2];
        }

        List<String> sources = days == 0
                ? List.of()
                : jdbc.query(
                        "SELECT DISTINCT source FROM weather_daily WHERE dataset_version_id = ? ORDER BY source ASC",
                        (rs, rowNum) -> rs.getString("source"),
                        datasetId
                );

        return new InternalDatasetMetadataDto.WeatherAvailability(
                days > 0,
                days,
                minDate,
                maxDate,
                List.copyOf(sources),
                weatherSha256
        );
    }

    private DatasetRecord requireReady(UUID datasetId) {
        List<DatasetRecord> rows = jdbc.query("""
            SELECT id, area_id, status, from_year, to_year, pixel_count, row_count, valid_count,
                   sha256, parent_dataset_version_id, weather_sha256, created_at, ready_at
            FROM dataset_version
            WHERE id = ?
            """,
            (rs, rowNum) -> {
                OffsetDateTime created = rs.getObject("created_at", OffsetDateTime.class);
                OffsetDateTime ready = rs.getObject("ready_at", OffsetDateTime.class);
                return new DatasetRecord(
                        rs.getObject("id", UUID.class),
                        rs.getObject("area_id", UUID.class),
                        rs.getString("status"),
                        rs.getObject("from_year", Integer.class),
                        rs.getObject("to_year", Integer.class),
                        rs.getLong("pixel_count"),
                        rs.getLong("row_count"),
                        rs.getLong("valid_count"),
                        rs.getString("sha256"),
                        rs.getObject("parent_dataset_version_id", UUID.class),
                        rs.getString("weather_sha256"),
                        created == null ? null : created.toInstant(),
                        ready == null ? null : ready.toInstant()
                );
            },
            datasetId
        );

        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found");
        }
        DatasetRecord d = rows.getFirst();
        if (!"READY".equals(d.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dataset is not READY");
        }
        if (d.fromYear() == null || d.toYear() == null || d.fromYear() > d.toYear()) {
            throw new IllegalStateException("READY dataset has invalid year range metadata");
        }
        return d;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
