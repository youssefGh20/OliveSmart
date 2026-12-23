package com.olivesmart.observation.service;

import com.olivesmart.observation.dto.DatasetStatisticsDto;
import com.olivesmart.observation.dto.GeoJsonPage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.server.ResponseStatusException;

import java.lang.reflect.Proxy;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class ObservationReadServiceTest {

    private static final UUID DATASET_ID = UUID.fromString("190dd400-30df-4b78-b1aa-125c51d32c95");
    private static final UUID AREA_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private StubJdbcTemplate jdbc;
    private ObservationReadService service;

    @BeforeEach
    void setUp() {
        jdbc = new StubJdbcTemplate();
        service = new ObservationReadService(jdbc);
    }

    @Test
    void getMapReturnsPaginatedGeoJsonAndSetsNextCursorWhenExtraRowExists() {
        jdbc.datasetRows = List.of(datasetRow(DATASET_ID, "READY", 2020, 2024, 11_173L, 2_904_979L, 2_128_814L));

        UUID pixel1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID pixel2 = UUID.fromString("00000000-0000-0000-0000-000000000002");
        UUID pixel3 = UUID.fromString("00000000-0000-0000-0000-000000000003");

        jdbc.mapRows = List.of(
                featureRow(pixel1, "PX_001", -5.35, 33.83, LocalDate.of(2024, 4, 16),
                        0.62f, 0.34f, 0.12f, 0.45f, true),
                featureRow(pixel2, "PX_002", -5.34, 33.84, null,
                        null, null, null, null, false),
                featureRow(pixel3, "PX_003", -5.33, 33.85, LocalDate.of(2024, 4, 16),
                        0.58f, 0.30f, 0.10f, 0.41f, true)
        );

        UUID cursor = UUID.fromString("00000000-0000-0000-0000-000000000000");
        GeoJsonPage page = service.getMap(DATASET_ID, 2024, 16, "-5.37,33.82,-5.33,33.86", cursor, 2);

        assertThat(page.type()).isEqualTo("FeatureCollection");
        assertThat(page.datasetVersion()).isEqualTo(DATASET_ID);
        assertThat(page.year()).isEqualTo(2024);
        assertThat(page.week()).isEqualTo(16);
        assertThat(page.weekStart()).isEqualTo(LocalDate.of(2024, 4, 15));
        assertThat(page.count()).isEqualTo(2);
        assertThat(page.nextCursor()).isEqualTo(pixel2);
        assertThat(page.features()).hasSize(2);

        GeoJsonPage.Feature validFeature = page.features().get(0);
        assertThat(validFeature.type()).isEqualTo("Feature");
        assertThat(validFeature.id()).isEqualTo(pixel1);
        assertThat(validFeature.geometry().type()).isEqualTo("Point");
        assertThat(validFeature.geometry().coordinates()).containsExactly(-5.35, 33.83);
        assertThat(validFeature.properties().pixelId()).isEqualTo(pixel1);
        assertThat(validFeature.properties().sourcePixelId()).isEqualTo("PX_001");
        assertThat(validFeature.properties().sceneDate()).isEqualTo(LocalDate.of(2024, 4, 16));
        assertThat(validFeature.properties().ndvi()).isEqualTo(0.62f);
        assertThat(validFeature.properties().ndre()).isEqualTo(0.34f);
        assertThat(validFeature.properties().ndwi()).isEqualTo(0.12f);
        assertThat(validFeature.properties().savi()).isEqualTo(0.45f);
        assertThat(validFeature.properties().valid()).isTrue();

        GeoJsonPage.Feature invalidFeature = page.features().get(1);
        assertThat(invalidFeature.id()).isEqualTo(pixel2);
        assertThat(invalidFeature.properties().valid()).isFalse();
        assertThat(invalidFeature.properties().ndvi()).isNull();
        assertThat(invalidFeature.properties().ndre()).isNull();
        assertThat(invalidFeature.properties().ndwi()).isNull();
        assertThat(invalidFeature.properties().savi()).isNull();
        assertThat(invalidFeature.properties().sceneDate()).isNull();
    }

    @Test
    void getMapUsesPreparedParametersForBboxCursorAndLimitPlusOne() {
        jdbc.datasetRows = List.of(datasetRow(DATASET_ID, "READY", 2020, 2024, 10L, 520L, 400L));
        jdbc.mapRows = List.of();

        UUID cursor = UUID.fromString("11111111-1111-1111-1111-111111111111");
        GeoJsonPage page = service.getMap(DATASET_ID, 2024, 1, " -5.37 , 33.82 , -5.33 , 33.86 ", cursor, 500);

        assertThat(page.weekStart()).isEqualTo(LocalDate.of(2024, 1, 1));
        assertThat(page.count()).isZero();
        assertThat(page.nextCursor()).isNull();
        assertThat(page.features()).isEmpty();

        assertThat(jdbc.lastMapSql).contains("FROM observation_ml");
        assertThat(jdbc.lastMapSql).contains("longitude BETWEEN ? AND ?");
        assertThat(jdbc.lastMapSql).contains("latitude BETWEEN ? AND ?");
        assertThat(jdbc.lastMapSql).contains("pixel_id > ?");
        assertThat(jdbc.lastMapSql).contains("ORDER BY pixel_id ASC LIMIT ?");
        assertThat(jdbc.lastMapSql).doesNotContain("-5.37");

        assertThat(jdbc.lastMapArgs).containsExactly(
                DATASET_ID, 2024, 1, -5.37d, -5.33d, 33.82d, 33.86d, cursor, 501
        );
    }

    @Test
    void getMapReturnsNullNextCursorWhenExactPageBoundaryReached() {
        jdbc.datasetRows = List.of(datasetRow(DATASET_ID, "READY", 2020, 2024, 2L, 100L, 90L));
        UUID pixel1 = UUID.fromString("00000000-0000-0000-0000-000000000001");
        UUID pixel2 = UUID.fromString("00000000-0000-0000-0000-000000000002");

        jdbc.mapRows = List.of(
                featureRow(pixel1, "PX_1", -5.35, 33.83, LocalDate.of(2024, 1, 2),
                        0.5f, 0.2f, 0.1f, 0.3f, true),
                featureRow(pixel2, "PX_2", -5.34, 33.84, LocalDate.of(2024, 1, 2),
                        0.6f, 0.3f, 0.1f, 0.4f, true)
        );

        GeoJsonPage page = service.getMap(DATASET_ID, 2024, 1, "   ", null, 2);

        assertThat(page.count()).isEqualTo(2);
        assertThat(page.nextCursor()).isNull();
        assertThat(page.features()).hasSize(2);
        assertThat(jdbc.lastMapSql).doesNotContain("longitude BETWEEN");
        assertThat(jdbc.lastMapSql).doesNotContain("pixel_id > ?");
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 53, 100})
    void getMapRejectsInvalidWeek(int week) {
        assertThatThrownBy(() -> service.getMap(DATASET_ID, 2024, week, null, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(jdbc.queryCount).isZero();
    }

    @ParameterizedTest
    @ValueSource(ints = {-10, 0, 2001, 5000})
    void getMapRejectsInvalidLimit(int limit) {
        assertThatThrownBy(() -> service.getMap(DATASET_ID, 2024, 16, null, null, limit))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(jdbc.queryCount).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "-5.37,33.82,-5.33",
            "-5.37,33.82,-5.33,33.86,1",
            "abc,33.82,-5.33,33.86",
            "-5.37,33.82,-5.33,",
            "NaN,33.82,-5.33,33.86",
            "-Infinity,33.82,-5.33,33.86",
            "-5.37,33.82,Infinity,33.86",
            "-5.33,33.82,-5.37,33.86",
            "-5.37,33.82,-5.37,33.86",
            "-5.37,33.86,-5.33,33.82",
            "-5.37,33.82,-5.33,33.82",
            "-181,33.82,-5.33,33.86",
            "-5.37,33.82,181,33.86",
            "-5.37,-91,-5.33,33.86",
            "-5.37,33.82,-5.33,91"
    })
    void getMapRejectsInvalidBbox(String bbox) {
        assertThatThrownBy(() -> service.getMap(DATASET_ID, 2024, 16, bbox, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(jdbc.queryCount).isZero();
    }

    @Test
    void getMapRejectsYearOutsideDatasetPeriod() {
        jdbc.datasetRows = List.of(datasetRow(DATASET_ID, "READY", 2020, 2024, 11_173L, 2_904_979L, 2_128_814L));

        assertThatThrownBy(() -> service.getMap(DATASET_ID, 2019, 16, null, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        assertThatThrownBy(() -> service.getMap(DATASET_ID, 2025, 16, null, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void getMapReturnsNotFoundForUnknownDataset() {
        jdbc.datasetRows = List.of();

        assertThatThrownBy(() -> service.getMap(DATASET_ID, 2024, 16, null, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @ParameterizedTest
    @ValueSource(strings = {"STAGING", "FAILED"})
    void getMapReturnsConflictForNonReadyDataset(String status) {
        jdbc.datasetRows = List.of(datasetRow(DATASET_ID, status, null, null, 0L, 0L, 0L));

        assertThatThrownBy(() -> service.getMap(DATASET_ID, 2024, 16, null, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void getStatisticsComputesExpectedDatasetAndYearlyMetrics() {
        jdbc.datasetRows = List.of(datasetRow(DATASET_ID, "READY", 2020, 2024, 11_173L, 2_904_979L, 2_128_814L));
        jdbc.yearRows = List.of(
                yearRow(2020, 580_995L, 383_694L, 0.5513),
                yearRow(2021, 580_996L, 419_205L, 0.5689),
                yearRow(2022, 580_996L, 435_633L, 0.5188),
                yearRow(2023, 580_996L, 427_477L, 0.5220),
                yearRow(2024, 580_996L, 462_805L, 0.5092)
        );
        jdbc.acquisitionLogRows = 265L;
        jdbc.weatherDays = 0L;

        DatasetStatisticsDto stats = service.getStatistics(DATASET_ID);

        assertThat(stats.datasetVersion()).isEqualTo(DATASET_ID);
        assertThat(stats.areaId()).isEqualTo(AREA_ID);
        assertThat(stats.status()).isEqualTo("READY");
        assertThat(stats.fromYear()).isEqualTo(2020);
        assertThat(stats.toYear()).isEqualTo(2024);
        assertThat(stats.pixels()).isEqualTo(11_173L);
        assertThat(stats.expectedObservations()).isEqualTo(2_904_980L);
        assertThat(stats.observations()).isEqualTo(2_904_979L);
        assertThat(stats.validObservations()).isEqualTo(2_128_814L);
        assertThat(stats.invalidObservations()).isEqualTo(776_165L);
        assertThat(stats.missingObservations()).isEqualTo(1L);
        assertThat(stats.validRatePercent()).isCloseTo(73.281562, within(1e-5));
        assertThat(stats.coverageRatePercent()).isCloseTo(99.999966, within(1e-5));
        assertThat(stats.acquisitionLogRows()).isEqualTo(265L);
        assertThat(stats.weatherDays()).isZero();
        assertThat(stats.yearly()).hasSize(5);

        DatasetStatisticsDto.YearStatistics y2020 = stats.yearly().getFirst();
        assertThat(y2020.year()).isEqualTo(2020);
        assertThat(y2020.expectedObservations()).isEqualTo(580_996L);
        assertThat(y2020.observations()).isEqualTo(580_995L);
        assertThat(y2020.validObservations()).isEqualTo(383_694L);
        assertThat(y2020.invalidObservations()).isEqualTo(197_301L);
        assertThat(y2020.missingObservations()).isEqualTo(1L);
        assertThat(y2020.validRatePercent()).isCloseTo(66.040844, within(1e-5));
        assertThat(y2020.meanNdvi()).isEqualTo(0.5513);
    }

    @Test
    void getStatisticsHandlesDivisionByZeroAndGapYearsSafely() {
        jdbc.datasetRows = List.of(datasetRow(DATASET_ID, "READY", 2020, 2021, 0L, 0L, 0L));
        jdbc.yearRows = List.of();
        jdbc.acquisitionLogRows = null;
        jdbc.weatherDays = null;

        DatasetStatisticsDto stats = service.getStatistics(DATASET_ID);

        assertThat(stats.expectedObservations()).isZero();
        assertThat(stats.observations()).isZero();
        assertThat(stats.validRatePercent()).isNull();
        assertThat(stats.coverageRatePercent()).isNull();
        assertThat(stats.acquisitionLogRows()).isZero();
        assertThat(stats.weatherDays()).isZero();
        assertThat(stats.yearly()).hasSize(2);
        assertThat(stats.yearly()).allSatisfy(year -> {
            assertThat(year.validRatePercent()).isNull();
            assertThat(year.meanNdvi()).isNull();
        });
    }

    @Test
    void getStatisticsReturnsNotFoundForUnknownDataset() {
        jdbc.datasetRows = List.of();

        assertThatThrownBy(() -> service.getStatistics(DATASET_ID))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void getStatisticsReturnsConflictForStagingDataset() {
        jdbc.datasetRows = List.of(datasetRow(DATASET_ID, "STAGING", null, null, 0L, 0L, 0L));

        assertThatThrownBy(() -> service.getStatistics(DATASET_ID))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    private static Map<String, Object> datasetRow(
            UUID id, String status, Integer fromYear, Integer toYear,
            long pixels, long rows, long validRows
    ) {
        Map<String, Object> row = new HashMap<>();
        row.put("id", id);
        row.put("area_id", AREA_ID);
        row.put("status", status);
        row.put("from_year", fromYear);
        row.put("to_year", toYear);
        row.put("pixel_count", pixels);
        row.put("row_count", rows);
        row.put("valid_count", validRows);
        return row;
    }

    private static Map<String, Object> featureRow(
            UUID pixelId, String sourcePixelId, double lon, double lat,
            LocalDate sceneDate, Float ndvi, Float ndre, Float ndwi, Float savi, boolean valid
    ) {
        Map<String, Object> row = new HashMap<>();
        row.put("pixel_id", pixelId);
        row.put("source_pixel_id", sourcePixelId);
        row.put("longitude", lon);
        row.put("latitude", lat);
        row.put("scene_date", sceneDate);
        row.put("ndvi", ndvi);
        row.put("ndre", ndre);
        row.put("ndwi", ndwi);
        row.put("savi", savi);
        row.put("valid", valid);
        return row;
    }

    private static Map<String, Object> yearRow(int year, long rows, long validRows, Double meanNdvi) {
        Map<String, Object> row = new HashMap<>();
        row.put("year", year);
        row.put("total_rows", rows);
        row.put("valid_rows", validRows);
        row.put("mean_ndvi", meanNdvi);
        return row;
    }

    private static ResultSet mapResultSet(Map<String, Object> row) {
        return (ResultSet) Proxy.newProxyInstance(
                ResultSet.class.getClassLoader(),
                new Class<?>[]{ResultSet.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    String column = (String) args[0];
                    Object value = row.get(column);
                    return switch (name) {
                        case "getObject" -> {
                            Class<?> type = (Class<?>) args[1];
                            yield value == null ? null : type.cast(value);
                        }
                        case "getString" -> (String) value;
                        case "getInt" -> value == null ? 0 : ((Number) value).intValue();
                        case "getLong" -> value == null ? 0L : ((Number) value).longValue();
                        case "getDouble" -> value == null ? 0.0 : ((Number) value).doubleValue();
                        case "getBoolean" -> value != null && (Boolean) value;
                        default -> throw new UnsupportedOperationException(name);
                    };
                }
        );
    }

    private static final class StubJdbcTemplate extends JdbcTemplate {
        List<Map<String, Object>> datasetRows = List.of();
        List<Map<String, Object>> mapRows = List.of();
        List<Map<String, Object>> yearRows = List.of();
        Long acquisitionLogRows = 0L;
        Long weatherDays = 0L;
        int queryCount = 0;
        String lastMapSql;
        Object[] lastMapArgs;

        @Override
        public <T> List<T> query(String sql, RowMapper<T> rowMapper, Object... args) {
            queryCount++;
            List<Map<String, Object>> source;
            if (sql.contains("FROM dataset_version")) {
                source = datasetRows;
            } else if (sql.contains("FROM observation_ml")) {
                lastMapSql = sql;
                lastMapArgs = args;
                source = mapRows;
            } else if (sql.contains("FROM observation")) {
                source = yearRows;
            } else {
                throw new AssertionError("Unexpected SQL: " + sql);
            }

            List<T> result = new ArrayList<>(source.size());
            for (int i = 0; i < source.size(); i++) {
                try {
                    result.add(rowMapper.mapRow(mapResultSet(source.get(i)), i));
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                }
            }
            return result;
        }

        @Override
        public <T> T queryForObject(String sql, Class<T> requiredType, Object... args) {
            queryCount++;
            Long value;
            if (sql.contains("FROM acquisition_log")) {
                value = acquisitionLogRows;
            } else if (sql.contains("FROM weather_daily")) {
                value = weatherDays;
            } else {
                throw new AssertionError("Unexpected SQL: " + sql);
            }
            return value == null ? null : requiredType.cast(value);
        }
    }
}
