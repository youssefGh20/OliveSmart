package com.olivesmart.observation.service;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class ObservationReadServiceIntegrationTest {

    private static final UUID DEFAULT_AREA = UUID.fromString("00000000-0000-4000-8000-000000000001");

    @Autowired
    private ObservationReadService readService;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void returnsNotFoundForUnknownDatasetVersion() {
        UUID unknown = UUID.randomUUID();

        assertThatThrownBy(() -> readService.getMap(unknown, 2024, 16, null, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);

        assertThatThrownBy(() -> readService.getStatistics(unknown))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void returnsConflictForStagingAndFailedDatasetVersions() {
        UUID stagingId = insertNonReadyDataset("STAGING", "a".repeat(64));
        UUID failedId = insertNonReadyDataset("FAILED", "b".repeat(64));

        assertThatThrownBy(() -> readService.getMap(stagingId, 2024, 16, null, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        assertThatThrownBy(() -> readService.getStatistics(stagingId))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        assertThatThrownBy(() -> readService.getMap(failedId, 2024, 16, null, null, 1000))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);

        assertThatThrownBy(() -> readService.getStatistics(failedId))
                .isInstanceOf(ResponseStatusException.class)
                .extracting(ex -> ((ResponseStatusException) ex).getStatusCode())
                .isEqualTo(HttpStatus.CONFLICT);
    }

    private UUID insertNonReadyDataset(String status, String sha256) {
        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO dataset_version(id, area_id, sha256, status)
            VALUES (?, ?, ?, ?)
            """, id, DEFAULT_AREA, sha256, status);
        return id;
    }
}
