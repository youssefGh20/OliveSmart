package com.olivesmart.observation;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.JSONObjectUtils;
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
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ObservationPhase4IntegrationTest.TestSecurityBeans.class)
class ObservationPhase4IntegrationTest {

    private static final String ISSUER = "http://127.0.0.1:8083";
    private static final UUID MEKNES_AREA = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_AREA = UUID.fromString("00000000-0000-4000-8000-000000000002");

    private static final UUID USER_LECTEUR = UUID.fromString("10000000-0000-4000-8000-000000000001");
    private static final UUID USER_AGRONOME = UUID.fromString("10000000-0000-4000-8000-000000000002");
    private static final UUID USER_ADMIN = UUID.fromString("10000000-0000-4000-8000-000000000003");
    private static final UUID USER_DISABLED = UUID.fromString("10000000-0000-4000-8000-000000000004");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private RSAKey testRsaKey;
    @Autowired private StubAuthAccessClient authClient;

    private UUID meknesDatasetId;
    private UUID otherAreaDatasetId;
    private UUID stagingDatasetId;
    private UUID pixel1;
    private UUID pixel2;
    private UUID pixel3;

    @BeforeEach
    void seedIsolatedTestDatabase() {
        String db = jdbc.queryForObject("SELECT current_database()", String.class);
        assertThat(db).isEqualTo("observation_test_db");

        jdbc.execute("TRUNCATE TABLE observation_outbox, weather_daily, acquisition_log, observation, import_job, dataset_version, pixel CASCADE");
        jdbc.update("DELETE FROM study_area WHERE id <> ?", MEKNES_AREA);
        jdbc.update("INSERT INTO study_area(id, name, description) VALUES (?, 'Fès – test zone', 'Isolated test zone')",
                OTHER_AREA);

        meknesDatasetId = UUID.randomUUID();
        otherAreaDatasetId = UUID.randomUUID();
        stagingDatasetId = UUID.randomUUID();

        pixel1 = UUID.fromString("00000000-0000-4000-8000-000000000101");
        pixel2 = UUID.fromString("00000000-0000-4000-8000-000000000102");
        pixel3 = UUID.fromString("00000000-0000-4000-8000-000000000103");
        UUID otherPixel = UUID.fromString("00000000-0000-4000-8000-000000000201");

        insertPixel(pixel1, MEKNES_AREA, "PX_M1", -5.35, 33.83, 520.0f);
        insertPixel(pixel2, MEKNES_AREA, "PX_M2", -5.34, 33.84, 535.5f);
        insertPixel(pixel3, MEKNES_AREA, "PX_M3", -5.33, 33.85, 510.0f);
        insertPixel(otherPixel, OTHER_AREA, "PX_F1", -4.99, 34.03, 410.0f);

        jdbc.update("""
            INSERT INTO dataset_version(id, area_id, sha256, status, from_year, to_year, row_count, valid_count, pixel_count, ready_at)
            VALUES (?, ?, ?, 'READY', 2020, 2024, 6, 4, 3, now())
            """, meknesDatasetId, MEKNES_AREA, "1".repeat(64));

        jdbc.update("""
            INSERT INTO dataset_version(id, area_id, sha256, status, from_year, to_year, row_count, valid_count, pixel_count, ready_at)
            VALUES (?, ?, ?, 'READY', 2020, 2024, 1, 1, 1, now())
            """, otherAreaDatasetId, OTHER_AREA, "2".repeat(64));

        jdbc.update("""
            INSERT INTO dataset_version(id, area_id, sha256, status, from_year, to_year, row_count, valid_count, pixel_count)
            VALUES (?, ?, ?, 'STAGING', 2020, 2024, 0, 0, 0)
            """, stagingDatasetId, MEKNES_AREA, "3".repeat(64));

        // Seed 2020-2021 historical reference + 2024 week 16 observations (including invalid ones with non-null raw values!)
        insertObs(meknesDatasetId, MEKNES_AREA, pixel1, 2020, 1, LocalDate.of(2020, 1, 2), 0.51f, 0.30f, -0.40f, 0.35f, (short) 4, (short) 1, 5.0f, true);
        insertObs(meknesDatasetId, MEKNES_AREA, pixel1, 2021, 1, LocalDate.of(2021, 1, 3), 0.55f, 0.32f, -0.42f, 0.37f, (short) 4, (short) 1, 2.0f, true);
        insertObs(meknesDatasetId, MEKNES_AREA, pixel1, 2024, 16, LocalDate.of(2024, 4, 16), 0.62f, 0.38f, -0.50f, 0.41f, (short) 4, (short) 1, 1.0f, true);
        // Invalid observation with raw values in DB -> observation_ml MUST mask them to NULL!
        insertObs(meknesDatasetId, MEKNES_AREA, pixel2, 2024, 16, LocalDate.of(2024, 4, 16), 0.99f, 0.99f, 0.99f, 0.99f, (short) 9, (short) 0, 88.0f, false);
        insertObs(meknesDatasetId, MEKNES_AREA, pixel3, 2020, 16, LocalDate.of(2020, 4, 16), 0.48f, 0.28f, -0.35f, 0.31f, (short) 4, (short) 1, 3.0f, true);
        insertObs(meknesDatasetId, MEKNES_AREA, pixel3, 2024, 16, null, -0.10f, -0.10f, -0.10f, -0.10f, (short) 8, (short) 0, 95.0f, false);

        insertObs(otherAreaDatasetId, OTHER_AREA, otherPixel, 2024, 16, LocalDate.of(2024, 4, 16), 0.50f, 0.25f, -0.30f, 0.32f, (short) 4, (short) 1, 4.0f, true);

        authClient.reset();
        authClient.grant(USER_LECTEUR, MEKNES_AREA, Set.of("LECTEUR"));
        authClient.grant(USER_AGRONOME, MEKNES_AREA, Set.of("AGRONOME"));
        // USER_ADMIN intentionally has NO grant on MEKNES_AREA by default!
        // USER_DISABLED intentionally denied by Auth Service (allowed=false)!
    }

    // -------------------------------------------------------------------------
    // Scenarios 1, 2, 10, 11: JWT validation, ID token rejection, Human/Service isolation
    // -------------------------------------------------------------------------

    @Test
    void enforcesJwtSignatureExpirationIssuerAudienceIdTokenRejectionAndHumanServiceIsolation() throws Exception {
        // 1. Missing JWT -> 401
        mockMvc.perform(get("/api/v1/datasets")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/observations/map")
                        .param("datasetVersion", meknesDatasetId.toString())
                        .param("year", "2024").param("week", "16"))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/internal/datasets/{id}", meknesDatasetId))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/internal/areas/{id}", MEKNES_AREA))
                .andExpect(status().isUnauthorized());

        // Minimal /actuator/health remains accessible without leaking details
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());

        // Unknown route denied by default
        mockMvc.perform(get("/unknown-debug-route")).andExpect(status().isUnauthorized());

        Instant now = Instant.now();
        // 2. Expired JWT -> 401
        String expired = signJwt(testRsaKey, ISSUER, "olivesmart-api", USER_LECTEUR.toString(),
                "user", List.of("LECTEUR"), "olivesmart.read", null, now.minusSeconds(600), now.minusSeconds(30));
        mockMvc.perform(get("/api/v1/datasets").header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized());

        // Wrong issuer -> 401
        String wrongIssuer = signJwt(testRsaKey, "https://evil.example", "olivesmart-api", USER_LECTEUR.toString(),
                "user", List.of("LECTEUR"), "olivesmart.read", null, now, now.plusSeconds(300));
        mockMvc.perform(get("/api/v1/datasets").header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIssuer))
                .andExpect(status().isUnauthorized());

        // Wrong audience -> 401
        String wrongAud = signJwt(testRsaKey, ISSUER, "wrong-audience", USER_LECTEUR.toString(),
                "user", List.of("LECTEUR"), "olivesmart.read", null, now, now.plusSeconds(300));
        mockMvc.perform(get("/api/v1/datasets").header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongAud))
                .andExpect(status().isUnauthorized());

        // Untrusted foreign key signature -> 401
        RSAKey foreignKey = new RSAKeyGenerator(2048).keyID("foreign").generate();
        String forged = signJwt(foreignKey, ISSUER, "olivesmart-api", USER_LECTEUR.toString(),
                "user", List.of("LECTEUR"), "olivesmart.read", null, now, now.plusSeconds(300));
        mockMvc.perform(get("/api/v1/datasets").header(HttpHeaders.AUTHORIZATION, "Bearer " + forged))
                .andExpect(status().isUnauthorized());

        // OIDC ID token (has azp, no scope, even if aud were manipulated) MUST be rejected -> 401
        String idToken = signJwt(testRsaKey, ISSUER, "olivesmart-api", USER_LECTEUR.toString(),
                "user", List.of("LECTEUR"), null, "olivesmart-dev-public", now, now.plusSeconds(300));
        mockMvc.perform(get("/api/v1/datasets").header(HttpHeaders.AUTHORIZATION, "Bearer " + idToken))
                .andExpect(status().isUnauthorized());

        // 10. Technical token cannot access human /api/v1/** APIs -> 401
        String datasetReadToken = signServiceJwt("analysis-service-client", "dataset:read");
        mockMvc.perform(get("/api/v1/datasets").header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/observations/map")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken)
                        .param("datasetVersion", meknesDatasetId.toString())
                        .param("year", "2024").param("week", "16"))
                .andExpect(status().isUnauthorized());

        // 11. Human token (even ADMIN) cannot access protected /internal/** APIs -> 401
        String adminToken = signHumanJwt(USER_ADMIN, List.of("ADMIN"));
        mockMvc.perform(get("/internal/datasets/{id}", meknesDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/internal/areas/{id}", MEKNES_AREA)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isUnauthorized());
    }

    // -------------------------------------------------------------------------
    // Scenarios 3, 4, 5, 6, 7, 8, 9: RBAC, Study-Area Grants, IDOR, Fail-Closed 503
    // -------------------------------------------------------------------------

    @Test
    void enforcesRolePolicyStudyAreaGrantsIdorProtectionDisabledUsersAndFailClosed503() throws Exception {
        String lecteurToken = signHumanJwt(USER_LECTEUR, List.of("LECTEUR"));
        String agronomeToken = signHumanJwt(USER_AGRONOME, List.of("AGRONOME"));
        String adminNoGrantToken = signHumanJwt(USER_ADMIN, List.of("ADMIN"));
        String disabledToken = signHumanJwt(USER_DISABLED, List.of("AGRONOME"));

        // 5. Authorized LECTEUR & AGRONOME can read geographic map (with masked invalid rows) and stats
        mockMvc.perform(get("/api/v1/observations/map")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken)
                        .param("datasetVersion", meknesDatasetId.toString())
                        .param("year", "2024").param("week", "16"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3))
                .andExpect(jsonPath("$.features[0].properties.valid").value(true))
                .andExpect(jsonPath("$.features[1].properties.valid").value(false))
                .andExpect(jsonPath("$.features[1].properties.ndvi").value(nullValue()))
                .andExpect(jsonPath("$.features[1].properties.savi").value(nullValue()));

        mockMvc.perform(get("/api/v1/datasets/{id}/stats", meknesDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.pixels").value(3));

        // Dataset & area listings only expose authorized areas
        mockMvc.perform(get("/api/v1/datasets").header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(meknesDatasetId.toString()));

        mockMvc.perform(get("/api/v1/areas").header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(MEKNES_AREA.toString()));

        // 4. IDOR protection: swapping dataset UUID to ungranted OTHER_AREA -> 403 Forbidden
        mockMvc.perform(get("/api/v1/observations/map")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken)
                        .param("datasetVersion", otherAreaDatasetId.toString())
                        .param("year", "2024").param("week", "16"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/datasets/{id}/stats", otherAreaDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/datasets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken)
                        .param("areaId", OTHER_AREA.toString()))
                .andExpect(status().isForbidden());

        // 3 & 6. LECTEUR cannot import ZIP or weather CSV -> 403
        MockMultipartFile dummyZip = new MockMultipartFile("file", "sample.zip", "application/zip", new byte[]{1, 2, 3});
        mockMvc.perform(multipart("/api/v1/imports")
                        .file(dummyZip)
                        .param("areaId", MEKNES_AREA.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken))
                .andExpect(status().isForbidden());

        // 7. ADMIN without study-area grant CANNOT read Meknes data -> 403!
        mockMvc.perform(get("/api/v1/observations/map")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminNoGrantToken)
                        .param("datasetVersion", meknesDatasetId.toString())
                        .param("year", "2024").param("week", "16"))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/datasets")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminNoGrantToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(0));

        // 8. Disabled user and revoked grant are rejected -> 403
        mockMvc.perform(get("/api/v1/observations/map")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + disabledToken)
                        .param("datasetVersion", meknesDatasetId.toString())
                        .param("year", "2024").param("week", "16"))
                .andExpect(status().isForbidden());

        authClient.revoke(USER_LECTEUR, MEKNES_AREA);
        mockMvc.perform(get("/api/v1/observations/map")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken)
                        .param("datasetVersion", meknesDatasetId.toString())
                        .param("year", "2024").param("week", "16"))
                .andExpect(status().isForbidden());

        // 9. Auth Service unavailable -> fail closed with 503 Service Unavailable
        authClient.unavailable = true;
        mockMvc.perform(get("/api/v1/observations/map")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken)
                        .param("datasetVersion", meknesDatasetId.toString())
                        .param("year", "2024").param("week", "16"))
                .andExpect(status().isServiceUnavailable());
    }

    // -------------------------------------------------------------------------
    // Scenarios 12, 13, 14: Internal Dataset / Observation / Weather APIs
    // -------------------------------------------------------------------------

    @Test
    void internalDatasetApisEnforceScopeReadyOnlyStableKeysetPaginationAndNullMasking() throws Exception {
        String datasetReadToken = signServiceJwt("analysis-service-client", "dataset:read");
        String wrongScopeToken = signServiceJwt("auth-service-internal-client", "area:read");

        // Wrong scope -> 403
        mockMvc.perform(get("/internal/datasets/{id}", meknesDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongScopeToken))
                .andExpect(status().isForbidden());

        // Non-READY dataset -> 409 Conflict
        mockMvc.perform(get("/internal/datasets/{id}", stagingDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken))
                .andExpect(status().isConflict());

        // Dataset metadata
        mockMvc.perform(get("/internal/datasets/{id}", meknesDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(meknesDatasetId.toString()))
                .andExpect(jsonPath("$.areaId").value(MEKNES_AREA.toString()))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.sha256").value("1".repeat(64)))
                .andExpect(jsonPath("$.availableYears[0]").value(2020))
                .andExpect(jsonPath("$.availableYears[1]").value(2021))
                .andExpect(jsonPath("$.availableYears[2]").value(2024))
                .andExpect(jsonPath("$.weather.available").value(false))
                .andExpect(jsonPath("$.weather.days").value(0));

        // 13 & 14. Keyset pagination across all 6 observations with limit=2 -> 3 pages, 0 duplicates, invalid masked
        Set<String> seenKeys = new HashSet<>();
        int invalidObserved = 0;
        int pages = 0;
        String cursorPixel = null;
        Integer cursorYear = null;
        Integer cursorWeek = null;

        while (true) {
            var req = get("/internal/datasets/{id}/observations", meknesDatasetId)
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken)
                    .param("limit", "2");
            if (cursorPixel != null) {
                req.param("cursorPixelId", cursorPixel)
                   .param("cursorYear", cursorYear.toString())
                   .param("cursorWeek", cursorWeek.toString());
            }
            String body = mockMvc.perform(req)
                    .andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
            Map<String, Object> page = JSONObjectUtils.parse(body);
            pages++;

            @SuppressWarnings("unchecked")
            List<Map<String, Object>> items = (List<Map<String, Object>>) page.get("items");
            for (Map<String, Object> item : items) {
                String key = item.get("pixelId") + ":" + item.get("year") + ":" + item.get("week");
                assertThat(seenKeys.add(key)).as("Duplicate observation key %s", key).isTrue();
                if (Boolean.FALSE.equals(item.get("valid"))) {
                    invalidObserved++;
                    assertThat(item.get("ndvi")).isNull();
                    assertThat(item.get("ndre")).isNull();
                    assertThat(item.get("ndwi")).isNull();
                    assertThat(item.get("savi")).isNull();
                }
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> next = (Map<String, Object>) page.get("nextCursor");
            if (next == null) break;
            cursorPixel = (String) next.get("pixelId");
            cursorYear = ((Number) next.get("year")).intValue();
            cursorWeek = ((Number) next.get("week")).intValue();
        }

        assertThat(pages).isEqualTo(3);
        assertThat(seenKeys).hasSize(6);
        assertThat(invalidObserved).isEqualTo(2);

        // Historical 2020-2021 seasonal reference window filtering
        mockMvc.perform(get("/internal/datasets/{id}/observations", meknesDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken)
                        .param("fromYear", "2020")
                        .param("toYear", "2021"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3))
                .andExpect(jsonPath("$.items[0].weekStart").value("2020-01-01"));
    }

    // -------------------------------------------------------------------------
    // Scenario 16: Versioned Weather CSV Import (Immutability, Provenance, Nulls, Validation)
    // -------------------------------------------------------------------------

    @Test
    void weatherCsvImportCreatesNewImmutableSnapshotPreservesNullsAndValidatesInput() throws Exception {
        String agronomeToken = signHumanJwt(USER_AGRONOME, List.of("AGRONOME"));
        String lecteurToken = signHumanJwt(USER_LECTEUR, List.of("LECTEUR"));
        String datasetReadToken = signServiceJwt("ml-service-client", "dataset:read");

        String csvFixture = """
                date,temperature_2m_mean,temperature_2m_max,precipitation_sum,et0_fao_evapotranspiration,source,available_at
                2024-04-15,18.4,24.8,0.0,4.2,open-meteo-era5,2024-04-16T06:00:00Z
                2024-04-16,19.1,,2.5,,open-meteo-era5,
                2024-04-17,17.8,23.2,0.0,3.9,open-meteo-era5,2024-04-18T06:00:00Z
                """;
        MockMultipartFile validFile = new MockMultipartFile(
                "file", "weather_daily_fixture.csv", "text/csv", csvFixture.getBytes(StandardCharsets.UTF_8));

        // LECTEUR cannot import weather -> 403
        mockMvc.perform(multipart("/api/v1/datasets/{id}/weather-imports", meknesDatasetId)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken))
                .andExpect(status().isForbidden());

        // AGRONOME imports weather -> 201 Created with NEW dataset version UUID
        String importJson = mockMvc.perform(multipart("/api/v1/datasets/{id}/weather-imports", meknesDatasetId)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.parentDatasetVersion").value(meknesDatasetId.toString()))
                .andExpect(jsonPath("$.status").value("READY"))
                .andExpect(jsonPath("$.weatherDays").value(3))
                .andExpect(jsonPath("$.createdNewVersion").value(true))
                .andReturn().getResponse().getContentAsString();
        UUID enrichedDatasetId = UUID.fromString((String) JSONObjectUtils.parse(importJson).get("datasetVersion"));
        assertThat(enrichedDatasetId).isNotEqualTo(meknesDatasetId);

        // Original READY snapshot MUST remain untouched (weatherDays=0)!
        mockMvc.perform(get("/internal/datasets/{id}", meknesDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weather.available").value(false))
                .andExpect(jsonPath("$.weather.days").value(0));

        // New versioned snapshot exposes weather (preserving nulls!) AND inherits satellite observations
        mockMvc.perform(get("/internal/datasets/{id}", enrichedDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.parentDatasetVersionId").value(meknesDatasetId.toString()))
                .andExpect(jsonPath("$.weather.available").value(true))
                .andExpect(jsonPath("$.weather.days").value(3))
                .andExpect(jsonPath("$.weather.sources[0]").value("open-meteo-era5"));

        mockMvc.perform(get("/internal/datasets/{id}/weather", enrichedDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(3))
                .andExpect(jsonPath("$.items[1].date").value("2024-04-16"))
                .andExpect(jsonPath("$.items[1].temperature2mMax").value(nullValue()))
                .andExpect(jsonPath("$.items[1].et0FaoEvapotranspiration").value(nullValue()))
                .andExpect(jsonPath("$.items[1].availableAt").value(nullValue()));

        mockMvc.perform(get("/internal/datasets/{id}/observations", enrichedDatasetId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + datasetReadToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.count").value(6));

        // Idempotent re-import of identical CSV returns 200 OK with same version UUID
        mockMvc.perform(multipart("/api/v1/datasets/{id}/weather-imports", meknesDatasetId)
                        .file(validFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.datasetVersion").value(enrichedDatasetId.toString()))
                .andExpect(jsonPath("$.createdNewVersion").value(false));

        // Invalid weather CSV (missing provenance source) rejected -> 400
        String missingSourceCsv = "date,temperature_2m_mean\n2024-04-15,18.4\n";
        MockMultipartFile badFile = new MockMultipartFile(
                "file", "bad.csv", "text/csv", missingSourceCsv.getBytes(StandardCharsets.UTF_8));
        mockMvc.perform(multipart("/api/v1/datasets/{id}/weather-imports", meknesDatasetId)
                        .file(badFile)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isBadRequest());
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private void insertPixel(UUID id, UUID areaId, String sourceId, double lon, double lat, float alt) {
        jdbc.update("""
            INSERT INTO pixel(id, area_id, source_pixel_id, longitude, latitude, altitude_m, geom)
            VALUES (?, ?, ?, ?, ?, ?, ST_Transform(ST_SetSRID(ST_MakePoint(?, ?), 4326), 32630))
            """, id, areaId, sourceId, lon, lat, alt, lon, lat);
    }

    private void insertObs(
            UUID datasetId, UUID areaId, UUID pixelId, int year, int week, LocalDate sceneDate,
            Float ndvi, Float ndre, Float ndwi, Float savi, Short qaScl, Short qaValid, Float cloud, boolean valid
    ) {
        LocalDate weekStart = LocalDate.of(year, 1, 1).plusDays(7L * (week - 1));
        jdbc.update("""
            INSERT INTO observation(dataset_version_id, area_id, pixel_id, year, week, week_start,
                                    scene_date, ndvi, ndre, ndwi, savi, qa_scl, qa_valid, scene_cloud, valid)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """, datasetId, areaId, pixelId, year, week, weekStart,
                sceneDate, ndvi, ndre, ndwi, savi, qaScl, qaValid, cloud, valid);
    }

    private String signHumanJwt(UUID userId, List<String> roles) throws Exception {
        Instant now = Instant.now();
        return signJwt(testRsaKey, ISSUER, "olivesmart-api", userId.toString(),
                "user", roles, "openid olivesmart.read olivesmart.write", null, now, now.plusSeconds(900));
    }

    private String signServiceJwt(String clientId, String scope) throws Exception {
        Instant now = Instant.now();
        return signJwt(testRsaKey, ISSUER, "olivesmart-internal", clientId,
                "service", null, scope, null, now, now.plusSeconds(600));
    }

    private static String signJwt(
            RSAKey key, String issuer, String audience, String subject,
            String tokenKind, List<String> roles, String scope, String azp,
            Instant iat, Instant exp
    ) throws Exception {
        var builder = new com.nimbusds.jwt.JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .issueTime(Date.from(iat))
                .expirationTime(Date.from(exp))
                .claim("token_kind", tokenKind);
        if (roles != null) builder.claim("roles", roles);
        if (scope != null) builder.claim("scope", scope);
        if (azp != null) builder.claim("azp", azp);

        var jwt = new com.nimbusds.jwt.SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                builder.build()
        );
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    @TestConfiguration
    static class TestSecurityBeans {
        @Bean
        RSAKey testRsaKey() throws Exception {
            return new RSAKeyGenerator(2048).keyID("test-obs-kid").generate();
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
        StubAuthAccessClient stubAuthAccessClient() {
            return new StubAuthAccessClient();
        }
    }

    static final class StubAuthAccessClient implements AuthAccessClient {
        private final Map<String, Set<String>> grants = new HashMap<>();
        boolean unavailable = false;

        void reset() {
            grants.clear();
            unavailable = false;
        }

        void grant(UUID userId, UUID areaId, Set<String> roles) {
            grants.put(userId + ":" + areaId, Set.copyOf(roles));
        }

        void revoke(UUID userId, UUID areaId) {
            grants.remove(userId + ":" + areaId);
        }

        @Override
        public AccessDecision checkAccess(UUID userId, UUID areaId) {
            if (unavailable) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Auth Service unavailable");
            }
            Set<String> roles = grants.get(userId + ":" + areaId);
            if (roles == null) {
                return new AccessDecision(false, Set.of());
            }
            return new AccessDecision(true, roles);
        }
    }
}
