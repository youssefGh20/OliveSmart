package com.olivesmart.observation.service;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.olivesmart.observation.client.AuthAccessClient;
import com.olivesmart.observation.security.ObservationJwtValidators;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(PixelQueryAndApiEndpointsIntegrationTest.TestConfig.class)
class PixelQueryAndApiEndpointsIntegrationTest {

    private static final String ISSUER = "http://127.0.0.1:8083";
    private static final UUID MEKNES_AREA = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_AREA = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID USER_LECTEUR = UUID.fromString("30000000-0000-4000-8000-000000000001");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private RSAKey testRsaKey;

    private UUID parentDatasetId;
    private UUID childWeatherDatasetId;
    private UUID stagingDatasetId;
    private UUID otherDatasetId;
    private UUID pixelId;

    @BeforeEach
    void seedIsolatedTestDatabase() {
        String db = jdbc.queryForObject("SELECT current_database()", String.class);
        assertThat(db).isEqualTo("observation_test_db");

        jdbc.execute("TRUNCATE TABLE observation_outbox, weather_daily, acquisition_log, observation, import_job, dataset_version, pixel CASCADE");
        jdbc.update("DELETE FROM study_area WHERE id <> ?", MEKNES_AREA);
        jdbc.update("INSERT INTO study_area(id, name, description) VALUES (?, 'Other zone', 'Test')", OTHER_AREA);

        parentDatasetId = UUID.randomUUID();
        childWeatherDatasetId = UUID.randomUUID();
        stagingDatasetId = UUID.randomUUID();
        otherDatasetId = UUID.randomUUID();
        pixelId = UUID.fromString("00000000-0000-4000-8000-000000000301");

        jdbc.update("""
            INSERT INTO pixel(id, area_id, source_pixel_id, longitude, latitude, altitude_m, geom)
            VALUES (?, ?, 'PX_S1', -5.35, 33.83, 520.0, ST_Transform(ST_SetSRID(ST_MakePoint(-5.35, 33.83), 4326), 32630))
            """, pixelId, MEKNES_AREA);

        jdbc.update("""
            INSERT INTO dataset_version(id, area_id, sha256, status, from_year, to_year, row_count, valid_count, pixel_count, ready_at)
            VALUES (?, ?, ?, 'READY', 2023, 2024, 3, 2, 1, now())
            """, parentDatasetId, MEKNES_AREA, "a".repeat(64));

        jdbc.update("""
            INSERT INTO dataset_version(id, area_id, parent_dataset_version_id, sha256, status, from_year, to_year, row_count, valid_count, pixel_count, ready_at)
            VALUES (?, ?, ?, ?, 'READY', 2023, 2024, 3, 2, 1, now())
            """, childWeatherDatasetId, MEKNES_AREA, parentDatasetId, "b".repeat(64));

        jdbc.update("""
            INSERT INTO dataset_version(id, area_id, sha256, status, from_year, to_year, row_count, valid_count, pixel_count)
            VALUES (?, ?, ?, 'STAGING', 2024, 2024, 0, 0, 0)
            """, stagingDatasetId, MEKNES_AREA, "c".repeat(64));

        jdbc.update("""
            INSERT INTO dataset_version(id, area_id, sha256, status, from_year, to_year, row_count, valid_count, pixel_count, ready_at)
            VALUES (?, ?, ?, 'READY', 2024, 2024, 0, 0, 0, now())
            """, otherDatasetId, OTHER_AREA, "d".repeat(64));

        insertObs(parentDatasetId, 2023, 50, LocalDate.of(2023, 12, 12), 0.52f, 0.31f, -0.35f, 0.36f, true);
        insertObs(parentDatasetId, 2024, 15, LocalDate.of(2024, 4, 10), 0.99f, 0.99f, 0.99f, 0.99f, false);
        insertObs(parentDatasetId, 2024, 16, LocalDate.of(2024, 4, 16), 0.64f, 0.39f, -0.48f, 0.42f, true);

        jdbc.update("""
            INSERT INTO weather_daily(dataset_version_id, area_id, date, temperature_2m_mean, temperature_2m_max, precipitation_sum, et0_fao_evapotranspiration, source)
            VALUES (?, ?, '2024-04-15', 18.5, 24.0, 0.0, 4.1, 'open-meteo-era5')
            """, childWeatherDatasetId, MEKNES_AREA);
    }

    @Test
    void pixelSeriesPaginatesMasksInvalidAndResolvesChildWeatherDataset() throws Exception {
        String token = signHumanJwt(USER_LECTEUR, List.of("LECTEUR"));

        // Page 1 (limit=2) returns 2023-W50 (valid) + 2024-W15 (invalid masked to null) with nextCursor=202415
        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", childWeatherDatasetId.toString())
                        .param("fromYear", "2023")
                        .param("toYear", "2024")
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.observations.length()").value(2))
                .andExpect(jsonPath("$.observations[0].year").value(2023))
                .andExpect(jsonPath("$.observations[0].week").value(50))
                .andExpect(jsonPath("$.observations[0].valid").value(true))
                .andExpect(jsonPath("$.observations[1].year").value(2024))
                .andExpect(jsonPath("$.observations[1].week").value(15))
                .andExpect(jsonPath("$.observations[1].valid").value(false))
                .andExpect(jsonPath("$.observations[1].ndvi").value(nullValue()))
                .andExpect(jsonPath("$.nextCursor").value(202415));

        // Page 2 using cursor=202415 returns final row with null nextCursor
        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", childWeatherDatasetId.toString())
                        .param("fromYear", "2023")
                        .param("toYear", "2024")
                        .param("cursor", "202415")
                        .param("limit", "2"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.observations.length()").value(1))
                .andExpect(jsonPath("$.observations[0].week").value(16))
                .andExpect(jsonPath("$.nextCursor").value(nullValue()));
    }

    @Test
    void pixelSeriesValidatesParametersAndEnforcesNotFoundAndAuthorization() throws Exception {
        String token = signHumanJwt(USER_LECTEUR, List.of("LECTEUR"));

        // Invalid ranges / cursor / limit -> 400
        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", parentDatasetId.toString())
                        .param("fromYear", "1899"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", parentDatasetId.toString())
                        .param("toYear", "2101"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", parentDatasetId.toString())
                        .param("fromYear", "2024").param("toYear", "2020"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", parentDatasetId.toString())
                        .param("limit", "0"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", parentDatasetId.toString())
                        .param("limit", "501"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", parentDatasetId.toString())
                        .param("cursor", "-1"))
                .andExpect(status().isBadRequest());

        // Non-READY dataset or unknown pixel -> 404
        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", stagingDatasetId.toString()))
                .andExpect(status().isNotFound());

        mockMvc.perform(get("/api/v1/pixels/{id}/series", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", parentDatasetId.toString()))
                .andExpect(status().isNotFound());

        // Unknown dataset -> 404 from ResourceAreaResolver
        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", UUID.randomUUID().toString()))
                .andExpect(status().isNotFound());

        // Ungranted area -> 403
        mockMvc.perform(get("/api/v1/pixels/{id}/series", pixelId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("datasetVersion", otherDatasetId.toString()))
                .andExpect(status().isForbidden());
    }

    @Test
    void humanWeatherAndStatusEndpointsReturnExpectedPayloads() throws Exception {
        String token = signHumanJwt(USER_LECTEUR, List.of("LECTEUR"));

        mockMvc.perform(get("/api/v1/datasets/{id}/weather", childWeatherDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .param("fromDate", "2024-04-01")
                        .param("toDate", "2024-04-30"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(1))
                .andExpect(jsonPath("$.items[0].date").value("2024-04-15"));

        mockMvc.perform(get("/api/v1/observations/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.service").value("observation-service"))
                .andExpect(jsonPath("$.status").value("running"))
                .andExpect(jsonPath("$.postgis").isNotEmpty());
    }

    private void insertObs(
            UUID datasetId, int year, int week, LocalDate sceneDate,
            float ndvi, float ndre, float ndwi, float savi, boolean valid
    ) {
        LocalDate weekStart = LocalDate.of(year, 1, 1).plusDays(7L * (week - 1));
        jdbc.update("""
            INSERT INTO observation(dataset_version_id, area_id, pixel_id, year, week, week_start,
                                    scene_date, ndvi, ndre, ndwi, savi, qa_scl, qa_valid, scene_cloud, valid)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 4, 1, 2.0, ?)
            """, datasetId, MEKNES_AREA, pixelId, year, week, weekStart, sceneDate, ndvi, ndre, ndwi, savi, valid);
    }

    private String signHumanJwt(UUID userId, List<String> roles) throws Exception {
        Instant now = Instant.now();
        var claims = new com.nimbusds.jwt.JWTClaimsSet.Builder()
                .issuer(ISSUER)
                .audience("olivesmart-api")
                .subject(userId.toString())
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(900)))
                .claim("token_kind", "user")
                .claim("roles", roles)
                .claim("scope", "openid olivesmart.read")
                .build();
        var jwt = new com.nimbusds.jwt.SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(testRsaKey.getKeyID()).build(),
                claims);
        jwt.sign(new RSASSASigner(testRsaKey));
        return jwt.serialize();
    }

    @TestConfiguration
    static class TestConfig {
        @Bean
        RSAKey testRsaKey() throws Exception {
            return new RSAKeyGenerator(2048).keyID("test-pixel-kid").generate();
        }

        @Bean("humanJwtDecoder")
        @Primary
        JwtDecoder testHumanJwtDecoder(RSAKey testRsaKey) throws Exception {
            return ObservationJwtValidators.humanJwtDecoderForPublicKey(
                    testRsaKey.toRSAPublicKey(), ISSUER, "olivesmart-api");
        }

        @Bean("internalJwtDecoder")
        @Primary
        JwtDecoder testInternalJwtDecoder(RSAKey testRsaKey) throws Exception {
            return ObservationJwtValidators.internalJwtDecoderForPublicKey(
                    testRsaKey.toRSAPublicKey(), ISSUER, "olivesmart-internal");
        }

        @Bean
        @Primary
        AuthAccessClient stubAuthAccessClient() {
            return (userId, areaId) -> MEKNES_AREA.equals(areaId)
                    ? new AuthAccessClient.AccessDecision(true, Set.of("LECTEUR"))
                    : new AuthAccessClient.AccessDecision(false, Set.of());
        }
    }
}
