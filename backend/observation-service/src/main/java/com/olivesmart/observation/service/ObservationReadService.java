package com.olivesmart.observation.service;

import com.olivesmart.observation.dto.DatasetStatisticsDto;
import com.olivesmart.observation.dto.GeoJsonPage;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class ObservationReadService {

    public static final int MAX_MAP_PAGE = 2000;
    private static final int WEEKS_PER_YEAR = 52;

    private final JdbcTemplate jdbc;

    public ObservationReadService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    private record DatasetMeta(
            UUID id, UUID areaId, String status, Integer fromYear, Integer toYear,
            long pixels, long rows, long validRows, UUID parentDatasetVersionId) {
        UUID observationSourceId() {
            return parentDatasetVersionId != null ? parentDatasetVersionId : id;
        }
    }

    private record Bounds(double west, double south, double east, double north) {}

    private record YearAggregate(int year, long rows, long validRows, Double meanNdvi) {}

    public GeoJsonPage getMap(
            UUID datasetVersion, int year, int week,
            String bbox, UUID cursor, int limit
    ) {
        if (week < 1 || week > WEEKS_PER_YEAR) {
            throw badRequest("Week must be between 1 and 52");
        }
        if (limit < 1 || limit > MAX_MAP_PAGE) {
            throw badRequest("Limit must be between 1 and " + MAX_MAP_PAGE);
        }

        Bounds bounds = parseBounds(bbox);
        DatasetMeta dataset = requireReady(datasetVersion);
        if (year < dataset.fromYear() || year > dataset.toYear()) {
            throw badRequest("Year outside the selected dataset period");
        }

        // All vegetation values come from the masking view, not raw observations.
        // The optional bbox compares exact original WGS84 coordinates.
        StringBuilder sql = new StringBuilder("""
            SELECT pixel_id, source_pixel_id, longitude, latitude, scene_date,
                   ndvi, ndre, ndwi, savi, valid
            FROM observation_ml
            WHERE dataset_version_id = ?
              AND year = ?
              AND week = ?
            """);

        List<Object> params = new ArrayList<>();
        params.add(dataset.observationSourceId());
        params.add(year);
        params.add(week);

        if (bounds != null) {
            sql.append("""
                AND longitude BETWEEN ? AND ?
                AND latitude BETWEEN ? AND ?
                """);
            params.add(bounds.west());
            params.add(bounds.east());
            params.add(bounds.south());
            params.add(bounds.north());
        }

        if (cursor != null) {
            sql.append(" AND pixel_id > ? ");
            params.add(cursor);
        }

        sql.append(" ORDER BY pixel_id ASC LIMIT ? ");
        // Fetch one extra entry to discover whether there is another page.
        params.add(limit + 1);

        List<GeoJsonPage.Feature> rows = jdbc.query(
                sql.toString(),
                (rs, rowNum) -> {
                    UUID pixelId = rs.getObject("pixel_id", UUID.class);
                    var geometry = new GeoJsonPage.PointGeometry(
                            "Point", List.of(rs.getDouble("longitude"), rs.getDouble("latitude")));
                    var properties = new GeoJsonPage.PixelProperties(
                            pixelId,
                            rs.getString("source_pixel_id"),
                            rs.getObject("scene_date", LocalDate.class),
                            rs.getObject("ndvi", Float.class),
                            rs.getObject("ndre", Float.class),
                            rs.getObject("ndwi", Float.class),
                            rs.getObject("savi", Float.class),
                            rs.getBoolean("valid")
                    );
                    return new GeoJsonPage.Feature("Feature", pixelId, geometry, properties);
                },
                params.toArray()
        );

        UUID nextCursor = null;
        if (rows.size() > limit) {
            rows = rows.subList(0, limit);
            nextCursor = rows.getLast().id();
        }

        LocalDate weekStart = LocalDate.of(year, 1, 1).plusDays(7L * (week - 1));

        return new GeoJsonPage("FeatureCollection", datasetVersion, year, week,
                weekStart, rows.size(), nextCursor, List.copyOf(rows));
    }

    public DatasetStatisticsDto getStatistics(UUID datasetVersion) {
        DatasetMeta d = requireReady(datasetVersion);
        UUID obsSourceId = d.observationSourceId();

        // Stats only for this dataset version. Do not mix sample and full versions.
        List<YearAggregate> aggregates = jdbc.query("""
            SELECT year,
                   count(*) AS total_rows,
                   count(*) FILTER (WHERE valid) AS valid_rows,
                   avg(ndvi) FILTER (WHERE valid) AS mean_ndvi
            FROM observation
            WHERE dataset_version_id = ?
            GROUP BY year
            ORDER BY year
            """,
            (rs, rowNum) -> new YearAggregate(
                    rs.getInt("year"),
                    rs.getLong("total_rows"),
                    rs.getLong("valid_rows"),
                    rs.getObject("mean_ndvi", Double.class)
            ),
            obsSourceId
        );

        Map<Integer, YearAggregate> byYear = new HashMap<>();
        for (YearAggregate a : aggregates) {
            byYear.put(a.year(), a);
        }

        // Nominal V5 calendar: every pixel, each of 52 weeks, each year.
        // A missing pixel-week is not the same as an invalid measurement.
        long expectedPerYear = d.pixels() * WEEKS_PER_YEAR;
        long expectedTotal = expectedPerYear * (d.toYear() - d.fromYear() + 1L);

        List<DatasetStatisticsDto.YearStatistics> yearly = new ArrayList<>();
        for (int y = d.fromYear(); y <= d.toYear(); y++) {
            YearAggregate a = byYear.getOrDefault(y, new YearAggregate(y, 0, 0, null));

            yearly.add(new DatasetStatisticsDto.YearStatistics(
                    y,
                    expectedPerYear,
                    a.rows(),
                    a.validRows(),
                    a.rows() - a.validRows(),
                    expectedPerYear - a.rows(),
                    percent(a.validRows(), a.rows()),
                    a.meanNdvi()
            ));
        }

        Long logRows = jdbc.queryForObject(
                "SELECT count(*) FROM acquisition_log WHERE dataset_version_id = ?",
                Long.class, obsSourceId);
        Long weatherDays = jdbc.queryForObject(
                "SELECT count(*) FROM weather_daily WHERE dataset_version_id = ?",
                Long.class, datasetVersion);

        return new DatasetStatisticsDto(
                d.id(), d.areaId(), d.status(), d.fromYear(), d.toYear(), d.pixels(),
                expectedTotal, d.rows(), d.validRows(), d.rows() - d.validRows(),
                expectedTotal - d.rows(),
                percent(d.validRows(), d.rows()),
                percent(d.rows(), expectedTotal),
                logRows == null ? 0 : logRows,
                weatherDays == null ? 0 : weatherDays,
                List.copyOf(yearly)
        );
    }

    private DatasetMeta requireReady(UUID datasetVersion) {
        List<DatasetMeta> rows = jdbc.query("""
            SELECT id, area_id, status, from_year, to_year, pixel_count, row_count, valid_count,
                   parent_dataset_version_id
            FROM dataset_version
            WHERE id = ?
            """,
            (rs, rowNum) -> new DatasetMeta(
                    rs.getObject("id", UUID.class),
                    rs.getObject("area_id", UUID.class),
                    rs.getString("status"),
                    rs.getObject("from_year", Integer.class),
                    rs.getObject("to_year", Integer.class),
                    rs.getLong("pixel_count"),
                    rs.getLong("row_count"),
                    rs.getLong("valid_count"),
                    rs.getObject("parent_dataset_version_id", UUID.class)
            ),
            datasetVersion
        );

        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found");
        }
        DatasetMeta d = rows.getFirst();
        if (!"READY".equals(d.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Dataset is not READY");
        }
        if (d.fromYear() == null || d.toYear() == null || d.fromYear() > d.toYear()) {
            throw new IllegalStateException("READY dataset has invalid year range metadata");
        }
        return d;
    }

    private static Bounds parseBounds(String value) {
        // Bounding box: west,south,east,north (longitude,latitude in degrees).
        if (value == null || value.isBlank()) return null;
        String[] parts = value.split(",", -1);
        if (parts.length != 4) throw badRequest("bbox must contain west,south,east,north");
        double[] coords = new double[4];
        try {
            for (int i = 0; i < 4; i++) {
                coords[i] = Double.parseDouble(parts[i].trim());
            }
        } catch (NumberFormatException ex) {
            throw badRequest("bbox coordinates must be numbers");
        }

        for (double coord : coords) {
            if (!Double.isFinite(coord)) throw badRequest("bbox coordinates must be finite");
        }
        double west = coords[0], south = coords[1], east = coords[2], north = coords[3];

        if (west < -180 || east > 180 || south < -90 || north > 90
                || west >= east || south >= north) {
            throw badRequest("Invalid or antimeridian-crossing bbox");
        }
        return new Bounds(west, south, east, north);
    }

    private static Double percent(long numerator, long denominator) {
        return denominator == 0 ? null : 100.0 * numerator / denominator;
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
