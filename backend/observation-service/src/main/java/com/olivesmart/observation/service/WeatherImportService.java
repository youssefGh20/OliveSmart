package com.olivesmart.observation.service;

import com.olivesmart.observation.dto.WeatherImportResultDto;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Imports daily regional weather CSVs into a NEW immutable READY dataset snapshot linked to
 * the root satellite observation dataset via parent_dataset_version_id.
 * Never mutates an existing READY snapshot and never fabricates missing values or timestamps.
 */
@Service
public class WeatherImportService {

    private static final long MAX_WEATHER_CSV_BYTES = 20L * 1024 * 1024;

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;

    public WeatherImportService(JdbcTemplate jdbc, DataSource dataSource) {
        this.jdbc = jdbc;
        this.transaction = new TransactionTemplate(new JdbcTransactionManager(dataSource));
    }

    private record BaseDataset(
            UUID id,
            UUID areaId,
            String status,
            Integer fromYear,
            Integer toYear,
            long rowCount,
            long validCount,
            long pixelCount,
            String sha256,
            UUID parentDatasetVersionId
    ) {}

    private record ParsedWeatherRow(
            LocalDate date,
            Float temperature2mMean,
            Float temperature2mMax,
            Float precipitationSum,
            Float et0FaoEvapotranspiration,
            String source,
            Instant availableAt
    ) {}

    public WeatherImportResultDto importWeatherCsv(
            UUID baseDatasetVersionId,
            MultipartFile file,
            String defaultSource
    ) throws IOException {
        if (file == null || file.isEmpty()) {
            throw badRequest("Upload a non-empty weather CSV file");
        }
        String filename = file.getOriginalFilename();
        if (filename == null || !filename.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            throw badRequest("Weather file must have a .csv extension");
        }
        if (file.getSize() > MAX_WEATHER_CSV_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Weather CSV exceeds 20 MiB limit");
        }

        BaseDataset base = requireReadyBase(baseDatasetVersionId);
        // If chaining off an earlier weather-enriched snapshot, resolve the root observation snapshot.
        BaseDataset root = base.parentDatasetVersionId() == null
                ? base
                : requireReadyBase(base.parentDatasetVersionId());

        byte[] rawBytes = file.getBytes();
        String weatherSha256 = sha256Hex(rawBytes);
        String combinedSha256 = sha256Hex((root.sha256() + ":weather:" + weatherSha256)
                .getBytes(StandardCharsets.UTF_8));

        String normalizedDefaultSource = (defaultSource == null || defaultSource.isBlank())
                ? null : defaultSource.trim();

        List<ParsedWeatherRow> rows = parseAndValidateCsv(rawBytes, normalizedDefaultSource);

        return transaction.execute(status -> {
            // Idempotency: if this exact (root + weather CSV) version already exists as READY, return it cleanly.
            List<UUID> existingIds = jdbc.query(
                    "SELECT id FROM dataset_version WHERE area_id = ? AND sha256 = ? AND status = 'READY'",
                    (rs, rowNum) -> rs.getObject("id", UUID.class),
                    root.areaId(), combinedSha256
            );
            if (!existingIds.isEmpty()) {
                return buildResult(existingIds.getFirst(), root, combinedSha256, weatherSha256, false);
            }

            UUID newVersionId = UUID.randomUUID();
            jdbc.update("""
                INSERT INTO dataset_version(
                    id, area_id, sha256, status, from_year, to_year,
                    row_count, valid_count, pixel_count,
                    parent_dataset_version_id, weather_sha256
                ) VALUES (?, ?, ?, 'STAGING', ?, ?, ?, ?, ?, ?, ?)
                """,
                newVersionId, root.areaId(), combinedSha256, root.fromYear(), root.toYear(),
                root.rowCount(), root.validCount(), root.pixelCount(),
                root.id(), weatherSha256
            );

            jdbc.batchUpdate("""
                INSERT INTO weather_daily(
                    dataset_version_id, date, temperature_2m_mean, temperature_2m_max,
                    precipitation_sum, et0_fao_evapotranspiration, source, available_at
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """,
                rows,
                500,
                (ps, row) -> {
                    ps.setObject(1, newVersionId);
                    ps.setObject(2, row.date());
                    setNullableFloat(ps, 3, row.temperature2mMean());
                    setNullableFloat(ps, 4, row.temperature2mMax());
                    setNullableFloat(ps, 5, row.precipitationSum());
                    setNullableFloat(ps, 6, row.et0FaoEvapotranspiration());
                    ps.setString(7, row.source());
                    if (row.availableAt() == null) {
                        ps.setNull(8, Types.TIMESTAMP_WITH_TIMEZONE);
                    } else {
                        ps.setTimestamp(8, Timestamp.from(row.availableAt()));
                    }
                }
            );

            jdbc.update("""
                UPDATE dataset_version
                SET status = 'READY', ready_at = now()
                WHERE id = ? AND status = 'STAGING'
                """, newVersionId);

            jdbc.update("""
                INSERT INTO observation_outbox(event_type, dataset_version_id, payload)
                VALUES (
                    'dataset.imported.v1',
                    ?,
                    jsonb_build_object(
                        'datasetVersion', ?::text,
                        'parentDatasetVersion', ?::text,
                        'areaId', ?::text,
                        'rows', ?,
                        'validRows', ?,
                        'pixels', ?,
                        'weatherDays', ?
                    )
                )
                """, newVersionId, newVersionId.toString(), root.id().toString(),
                    root.areaId().toString(), root.rowCount(), root.validCount(),
                    root.pixelCount(), rows.size());

            return buildResult(newVersionId, root, combinedSha256, weatherSha256, true);
        });
    }

    private WeatherImportResultDto buildResult(
            UUID versionId, BaseDataset root, String combinedSha256, String weatherSha256, boolean createdNew
    ) {
        List<Object[]> summary = jdbc.query("""
            SELECT count(*) AS days, min(date) AS min_date, max(date) AS max_date
            FROM weather_daily WHERE dataset_version_id = ?
            """,
            (rs, rowNum) -> new Object[]{
                    rs.getLong("days"),
                    rs.getObject("min_date", LocalDate.class),
                    rs.getObject("max_date", LocalDate.class)
            },
            versionId
        );
        long days = summary.isEmpty() ? 0 : (Long) summary.getFirst()[0];
        LocalDate minDate = summary.isEmpty() ? null : (LocalDate) summary.getFirst()[1];
        LocalDate maxDate = summary.isEmpty() ? null : (LocalDate) summary.getFirst()[2];

        List<String> sources = jdbc.query(
                "SELECT DISTINCT source FROM weather_daily WHERE dataset_version_id = ? ORDER BY source ASC",
                (rs, rowNum) -> rs.getString("source"),
                versionId
        );

        return new WeatherImportResultDto(
                versionId,
                root.id(),
                root.areaId(),
                "READY",
                combinedSha256,
                weatherSha256,
                days,
                minDate,
                maxDate,
                List.copyOf(sources),
                createdNew
        );
    }

    private BaseDataset requireReadyBase(UUID datasetId) {
        List<BaseDataset> rows = jdbc.query("""
            SELECT id, area_id, status, from_year, to_year, row_count, valid_count, pixel_count,
                   sha256, parent_dataset_version_id
            FROM dataset_version
            WHERE id = ?
            """,
            (rs, rowNum) -> new BaseDataset(
                    rs.getObject("id", UUID.class),
                    rs.getObject("area_id", UUID.class),
                    rs.getString("status"),
                    rs.getObject("from_year", Integer.class),
                    rs.getObject("to_year", Integer.class),
                    rs.getLong("row_count"),
                    rs.getLong("valid_count"),
                    rs.getLong("pixel_count"),
                    rs.getString("sha256"),
                    rs.getObject("parent_dataset_version_id", UUID.class)
            ),
            datasetId
        );
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Base dataset version not found");
        }
        BaseDataset base = rows.getFirst();
        if (!"READY".equals(base.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Base dataset version is not READY");
        }
        return base;
    }

    private static List<ParsedWeatherRow> parseAndValidateCsv(byte[] rawBytes, String defaultSource)
            throws IOException {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new ByteArrayInputStream(rawBytes), StandardCharsets.UTF_8))) {
            String headerLine = reader.readLine();
            if (headerLine == null || headerLine.isBlank()) {
                throw badRequest("Weather CSV is missing a header row");
            }
            // Strip UTF-8 BOM if present
            if (headerLine.startsWith("\uFEFF")) {
                headerLine = headerLine.substring(1);
            }

            List<String> headers = splitCsvLine(headerLine);
            Map<String, Integer> columns = new HashMap<>();
            for (int i = 0; i < headers.size(); i++) {
                String col = headers.get(i).trim().toLowerCase(Locale.ROOT);
                if (!col.isEmpty()) {
                    columns.put(col, i);
                }
            }

            Integer dateIdx = columns.get("date");
            if (dateIdx == null) {
                throw badRequest("Weather CSV must contain a 'date' column");
            }
            Integer tempMeanIdx = columns.get("temperature_2m_mean");
            Integer tempMaxIdx = columns.get("temperature_2m_max");
            Integer precipIdx = columns.get("precipitation_sum");
            Integer et0Idx = columns.get("et0_fao_evapotranspiration");
            Integer sourceIdx = columns.get("source");
            Integer availableAtIdx = columns.get("available_at");

            List<ParsedWeatherRow> parsed = new ArrayList<>();
            Set<LocalDate> seenDates = new HashSet<>();
            int lineNum = 1;
            String line;
            while ((line = reader.readLine()) != null) {
                lineNum++;
                if (line.isBlank()) continue;

                List<String> cells = splitCsvLine(line);
                if (cells.size() != headers.size()) {
                    throw badRequest("Malformed CSV row at line " + lineNum + ": column count mismatch");
                }

                String rawDate = cells.get(dateIdx).trim();
                LocalDate date;
                try {
                    date = LocalDate.parse(rawDate);
                } catch (DateTimeParseException ex) {
                    throw badRequest("Invalid ISO date at line " + lineNum);
                }
                if (!seenDates.add(date)) {
                    throw badRequest("Duplicate weather date " + date + " at line " + lineNum);
                }

                Float tempMean = parseNullableFloat(cells, tempMeanIdx, "temperature_2m_mean", lineNum);
                Float tempMax = parseNullableFloat(cells, tempMaxIdx, "temperature_2m_max", lineNum);
                Float precip = parseNullableFloat(cells, precipIdx, "precipitation_sum", lineNum);
                Float et0 = parseNullableFloat(cells, et0Idx, "et0_fao_evapotranspiration", lineNum);

                if (precip != null && precip < 0f) {
                    throw badRequest("Negative precipitation_sum at line " + lineNum);
                }
                if (et0 != null && et0 < 0f) {
                    throw badRequest("Negative et0_fao_evapotranspiration at line " + lineNum);
                }

                String rowSource = sourceIdx == null ? null : cells.get(sourceIdx).trim();
                String effectiveSource = (rowSource == null || rowSource.isEmpty()) ? defaultSource : rowSource;
                if (effectiveSource == null || effectiveSource.isBlank()) {
                    throw badRequest("Missing weather provenance 'source' at line " + lineNum
                            + " (provide a source column or defaultSource parameter)");
                }

                Instant availableAt = parseNullableInstant(cells, availableAtIdx, lineNum);

                parsed.add(new ParsedWeatherRow(date, tempMean, tempMax, precip, et0, effectiveSource, availableAt));
            }

            if (parsed.isEmpty()) {
                throw badRequest("Weather CSV contains no data rows");
            }
            return parsed;
        }
    }

    private static Float parseNullableFloat(List<String> cells, Integer idx, String field, int lineNum) {
        if (idx == null) return null;
        String value = cells.get(idx).trim();
        if (value.isEmpty() || value.equalsIgnoreCase("null") || value.equalsIgnoreCase("na")) {
            return null;
        }
        try {
            float parsed = Float.parseFloat(value);
            if (!Float.isFinite(parsed)) {
                throw badRequest("Non-finite " + field + " value at line " + lineNum);
            }
            return parsed;
        } catch (NumberFormatException ex) {
            throw badRequest("Invalid numeric " + field + " value at line " + lineNum);
        }
    }

    private static Instant parseNullableInstant(List<String> cells, Integer idx, int lineNum) {
        if (idx == null) return null;
        String value = cells.get(idx).trim();
        if (value.isEmpty() || value.equalsIgnoreCase("null")) {
            return null;
        }
        try {
            return OffsetDateTime.parse(value).toInstant();
        } catch (DateTimeParseException ex) {
            try {
                return Instant.parse(value);
            } catch (DateTimeParseException ex2) {
                throw badRequest("Invalid ISO-8601 available_at timestamp at line " + lineNum);
            }
        }
    }

    private static List<String> splitCsvLine(String line) {
        List<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    current.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (c == ',' && !inQuotes) {
                result.add(current.toString());
                current.setLength(0);
            } else {
                current.append(c);
            }
        }
        result.add(current.toString());
        return result;
    }

    private static void setNullableFloat(java.sql.PreparedStatement ps, int index, Float value)
            throws java.sql.SQLException {
        if (value == null) {
            ps.setNull(index, Types.REAL);
        } else {
            ps.setFloat(index, value);
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 unavailable", ex);
        }
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
