package com.olivesmart.observation.service;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.olivesmart.observation.client.AuthAccessClient;
import com.olivesmart.observation.dto.ImportStatus;
import com.olivesmart.observation.security.ObservationJwtValidators;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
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

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.LockSupport;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ObservationImportAndZipIntegrationTest.TestConfig.class)
class ObservationImportAndZipIntegrationTest {

    private static final String ISSUER = "http://127.0.0.1:8083";
    private static final UUID MEKNES_AREA = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID OTHER_AREA = UUID.fromString("00000000-0000-4000-8000-000000000002");
    private static final UUID USER_AGRONOME = UUID.fromString("20000000-0000-4000-8000-000000000001");

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbc;
    @Autowired private DataSource dataSource;
    @Autowired private ObservationImportService importService;
    @Autowired private ZipObservationLoader zipLoader;
    @Autowired private RSAKey testRsaKey;

    @BeforeEach
    void resetIsolatedTestDatabase() {
        String db = jdbc.queryForObject("SELECT current_database()", String.class);
        assertThat(db).isEqualTo("observation_test_db");

        jdbc.execute("TRUNCATE TABLE observation_outbox, weather_daily, acquisition_log, observation, import_job, dataset_version, pixel CASCADE");
        jdbc.update("DELETE FROM study_area WHERE id <> ?", MEKNES_AREA);
        jdbc.update("INSERT INTO study_area(id, name, description) VALUES (?, 'Other zone', 'Test zone')", OTHER_AREA);
    }

    @Test
    void fullZipImportSucceedsSupportsIdempotencyAndProtectsJobStatusEndpoint() throws Exception {
        String agronomeToken = signHumanJwt(USER_AGRONOME, List.of("AGRONOME"));
        byte[] zipBytes = buildValidObservationZip();
        MockMultipartFile upload = new MockMultipartFile(
                "file", "folder\\olive_2024.zip", "application/zip", zipBytes);

        // Submit ZIP via POST /api/v1/imports
        String acceptedJson = mockMvc.perform(multipart("/api/v1/imports")
                        .file(upload)
                        .param("areaId", MEKNES_AREA.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        UUID jobId = UUID.fromString((String) JSONObjectUtils.parse(acceptedJson).get("id"));

        // Poll GET /api/v1/imports/{id} until async worker finishes
        ImportStatus finalStatus = waitForTerminalStatus(jobId);
        assertThat(finalStatus.status()).isEqualTo("SUCCEEDED");
        assertThat(finalStatus.datasetStatus()).isEqualTo("READY");
        assertThat(finalStatus.rows()).isEqualTo(2L);
        assertThat(finalStatus.validRows()).isEqualTo(1L);
        assertThat(finalStatus.pixels()).isEqualTo(2L);
        assertThat(finalStatus.fromYear()).isEqualTo(2024);
        assertThat(finalStatus.toYear()).isEqualTo(2024);

        // Verify GET /api/v1/imports/{id} returns SUCCEEDED and GET /api/v1/datasets?areaId=... lists dataset
        mockMvc.perform(get("/api/v1/imports/{id}", jobId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.datasetStatus").value("READY"));

        mockMvc.perform(get("/api/v1/datasets")
                        .param("areaId", MEKNES_AREA.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(finalStatus.datasetVersionId().toString()));

        // Outbox row created atomically
        Integer outboxCount = jdbc.queryForObject(
                "SELECT count(*) FROM observation_outbox WHERE dataset_version_id = ? AND event_type = 'dataset.imported.v1'",
                Integer.class, finalStatus.datasetVersionId());
        assertThat(outboxCount).isEqualTo(1);

        // Re-uploading the exact same ZIP is idempotent and returns the same jobId
        String duplicateJson = mockMvc.perform(multipart("/api/v1/imports")
                        .file(upload)
                        .param("areaId", MEKNES_AREA.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isAccepted())
                .andReturn().getResponse().getContentAsString();
        assertThat(JSONObjectUtils.parse(duplicateJson).get("id")).isEqualTo(jobId.toString());

        // Unknown job UUID -> 404
        mockMvc.perform(get("/api/v1/imports/{id}", UUID.randomUUID())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isNotFound());

        // Job belonging to an ungranted area -> 403 Forbidden (IDOR protection)
        UUID otherDataset = UUID.randomUUID();
        UUID otherJob = UUID.randomUUID();
        jdbc.update("INSERT INTO dataset_version(id, area_id, sha256, status) VALUES (?, ?, ?, 'READY')",
                otherDataset, OTHER_AREA, "8".repeat(64));
        jdbc.update("INSERT INTO import_job(id, dataset_version_id, original_filename, status) VALUES (?, ?, 'other.zip', 'SUCCEEDED')",
                otherJob, otherDataset);
        mockMvc.perform(get("/api/v1/imports/{id}", otherJob)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void importServiceValidatesInputsHandlesFailedArchiveRetryAndStartupRecovery() throws Exception {
        String agronomeToken = signHumanJwt(USER_AGRONOME, List.of("AGRONOME"));

        // Empty file -> 400
        MockMultipartFile emptyZip = new MockMultipartFile("file", "empty.zip", "application/zip", new byte[0]);
        mockMvc.perform(multipart("/api/v1/imports")
                        .file(emptyZip)
                        .param("areaId", MEKNES_AREA.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isBadRequest());

        // Non-zip extension -> 400
        MockMultipartFile notAZip = new MockMultipartFile("file", "data.csv", "text/csv", "a,b\n1,2\n".getBytes());
        mockMvc.perform(multipart("/api/v1/imports")
                        .file(notAZip)
                        .param("areaId", MEKNES_AREA.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken))
                .andExpect(status().isBadRequest());

        // Unknown study area -> 404 directly from service
        MockMultipartFile validFile = new MockMultipartFile("file", "test.zip", "application/zip", buildValidObservationZip());
        assertThatThrownBy(() -> importService.submit(validFile, UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

        // Corrupt ZIP fails asynchronously and can be retried after FAILED state
        MockMultipartFile corruptZip = new MockMultipartFile(
                "file", "corrupt.zip", "application/zip", "not-a-real-zip".getBytes(StandardCharsets.UTF_8));
        ImportStatus firstAttempt = importService.submit(corruptZip, MEKNES_AREA);
        ImportStatus failedStatus = waitForTerminalStatus(firstAttempt.id());
        assertThat(failedStatus.status()).isEqualTo("FAILED");
        assertThat(failedStatus.datasetStatus()).isEqualTo("FAILED");
        assertThat(failedStatus.errorCode()).isEqualTo("IMPORT_FAILED");

        // Re-submitting same FAILED archive creates a new job attempt
        ImportStatus secondAttempt = importService.submit(corruptZip, MEKNES_AREA);
        assertThat(secondAttempt.id()).isNotEqualTo(firstAttempt.id());
        waitForTerminalStatus(secondAttempt.id());

        // recoverInterruptedImports marks stuck QUEUED/STAGING rows as FAILED/INTERRUPTED
        UUID stuckDataset = UUID.randomUUID();
        UUID stuckJob = UUID.randomUUID();
        jdbc.update("INSERT INTO dataset_version(id, area_id, sha256, status) VALUES (?, ?, ?, 'STAGING')",
                stuckDataset, MEKNES_AREA, "9".repeat(64));
        jdbc.update("INSERT INTO import_job(id, dataset_version_id, original_filename, status) VALUES (?, ?, 'stuck.zip', 'QUEUED')",
                stuckJob, stuckDataset);

        importService.recoverInterruptedImports();

        ImportStatus recovered = importService.getStatus(stuckJob);
        assertThat(recovered.status()).isEqualTo("FAILED");
        assertThat(recovered.errorCode()).isEqualTo("INTERRUPTED");
        assertThat(recovered.datasetStatus()).isEqualTo("FAILED");

        // Empty/null area collection returns empty list; unknown jobId throws 404
        assertThat(importService.datasetsForAreas(null)).isEmpty();
        assertThat(importService.datasetsForAreas(List.of())).isEmpty();
        assertThatThrownBy(() -> importService.getStatus(UUID.randomUUID()))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
    }

    @Test
    void zipLoaderEnforcesTransactionGuardSafePathsEntryLimitsDuplicateCheckAndBudget(@TempDir Path tempDir) throws Exception {
        UUID datasetId = UUID.randomUUID();
        UUID jobId = UUID.randomUUID();

        // 1. Auto-commit connection rejected
        Path emptyZip = writeZip(tempDir.resolve("only-log.zip"), Map.of(
                "olive_weeks_log.csv", "year,week,week_start,n_scenes,min_scene_cloud\n2024,16,2024-04-15,1,5.0\n"));
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(true);
            assertThatThrownBy(() -> zipLoader.load(conn, emptyZip, datasetId, MEKNES_AREA, jobId))
                    .isInstanceOf(IllegalStateException.class);
        }

        // 2. Path traversal entry rejected
        Path traversalZip = writeZip(tempDir.resolve("traversal.zip"), Map.of(
                "../olive_pixels_2024_part1.csv", "header\n"));
        assertLoaderThrowsIo(traversalZip, datasetId, jobId, "Unsafe ZIP path");

        // 3. Absolute / Windows drive path rejected
        Path absZip = writeZip(tempDir.resolve("abs.zip"), Map.of(
                "/olive_pixels_2024_part1.csv", "header\n"));
        assertLoaderThrowsIo(absZip, datasetId, jobId, "Unsafe ZIP path");

        // 4. Duplicate CSV member name across subdirectories rejected
        String validHeader = "pixel_id,longitude,latitude,altitude_m,year,week,week_start,season,date_yyyymmdd,NDVI,NDRE,NDWI,SAVI,qa_scl,qa_valid,scene_cloud\n";
        Map<String, String> dupEntries = new LinkedHashMap<>();
        dupEntries.put("a/olive_pixels_2024_part1.csv", validHeader);
        dupEntries.put("b/olive_pixels_2024_part1.csv", validHeader);
        Path dupZip = writeZip(tempDir.resolve("dup.zip"), dupEntries);
        assertLoaderThrowsIo(dupZip, datasetId, jobId, "Duplicate CSV member");

        // 5. Too many ZIP entries (> 100) rejected
        Map<String, String> manyEntries = new LinkedHashMap<>();
        for (int i = 0; i < 101; i++) {
            manyEntries.put("file_" + i + ".txt", "x");
        }
        Path manyZip = writeZip(tempDir.resolve("many.zip"), manyEntries);
        assertLoaderThrowsIo(manyZip, datasetId, jobId, "too many members");

        // 6. No pixel CSV records found (only log) rejected
        assertLoaderThrowsIo(emptyZip, datasetId, jobId, "No olive_pixels");

        // 7. BudgetInputStream enforces byte budget on both single-byte and bulk reads
        byte[] payload = "1234567890".getBytes(StandardCharsets.UTF_8);
        try (var okStream = new ZipObservationLoader.BudgetInputStream(
                new ByteArrayInputStream(payload), new long[]{10})) {
            assertThat(okStream.read()).isEqualTo('1');
            byte[] buf = new byte[9];
            assertThat(okStream.read(buf, 0, 9)).isEqualTo(9);
            assertThat(okStream.read()).isEqualTo(-1);
        }
        try (var overStream = new ZipObservationLoader.BudgetInputStream(
                new ByteArrayInputStream(payload), new long[]{3})) {
            byte[] buf = new byte[5];
            assertThatThrownBy(() -> overStream.read(buf, 0, 5))
                    .isInstanceOf(IOException.class)
                    .hasMessageContaining("budget exceeded");
        }
    }

    private void assertLoaderThrowsIo(Path archive, UUID datasetId, UUID jobId, String expectedMsg) throws Exception {
        try (Connection conn = dataSource.getConnection()) {
            conn.setAutoCommit(false);
            try {
                assertThatThrownBy(() -> zipLoader.load(conn, archive, datasetId, MEKNES_AREA, jobId))
                        .isInstanceOf(IOException.class)
                        .hasMessageContaining(expectedMsg);
            } finally {
                conn.rollback();
            }
        }
    }

    private ImportStatus waitForTerminalStatus(UUID jobId) {
        Instant deadline = Instant.now().plus(Duration.ofSeconds(15));
        ImportStatus status = importService.getStatus(jobId);
        while (("QUEUED".equals(status.status()) || "RUNNING".equals(status.status()))
                && Instant.now().isBefore(deadline)) {
            LockSupport.parkNanos(50_000_000L);
            status = importService.getStatus(jobId);
        }
        return status;
    }

    private static byte[] buildValidObservationZip() throws IOException {
        String pixelCsv = """
                pixel_id,longitude,latitude,altitude_m,year,week,week_start,season,date_yyyymmdd,NDVI,NDRE,NDWI,SAVI,qa_scl,qa_valid,scene_cloud
                PX_Z1,-5.35,33.83,520.0,2024,16,2024-04-15,spring,20240416,0.61,0.34,-0.45,0.40,4,1,2.0
                PX_Z2,-5.34,33.84,525.0,2024,16,2024-04-15,spring,20240416,0.95,0.95,0.95,0.95,9,0,90.0
                """;
        String logCsv = """
                year,week,week_start,n_scenes,min_scene_cloud
                2024,16,2024-04-15,2,2.0
                """;
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            zos.putNextEntry(new ZipEntry("nested/"));
            zos.closeEntry();
            addZipEntry(zos, "__MACOSX/._olive_pixels_2024_part1.csv", "ignore");
            addZipEntry(zos, "nested/.DS_Store", "ignore");
            addZipEntry(zos, "nested/README.txt", "ignore");
            addZipEntry(zos, "nested/olive_pixels_2024_part1.csv", pixelCsv);
            addZipEntry(zos, "nested/olive_weeks_log.csv", logCsv);
        }
        return baos.toByteArray();
    }

    private static Path writeZip(Path target, Map<String, String> entries) throws IOException {
        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(target), StandardCharsets.UTF_8)) {
            for (var entry : entries.entrySet()) {
                addZipEntry(zos, entry.getKey(), entry.getValue());
            }
        }
        return target;
    }

    private static void addZipEntry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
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
                .claim("scope", "openid olivesmart.read olivesmart.write")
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
            return new RSAKeyGenerator(2048).keyID("test-import-kid").generate();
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
                    ? new AuthAccessClient.AccessDecision(true, Set.of("AGRONOME"))
                    : new AuthAccessClient.AccessDecision(false, Set.of());
        }
    }
}
