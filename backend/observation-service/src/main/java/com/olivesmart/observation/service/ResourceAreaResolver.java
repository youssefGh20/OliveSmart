package com.olivesmart.observation.service;

import com.olivesmart.observation.dto.StudyAreaSummary;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/**
 * Resolves the authoritative study area UUID from the database for datasets, import jobs,
 * and study area listings so callers cannot bypass authorization by swapping UUIDs.
 */
@Service
public class ResourceAreaResolver {

    private final JdbcTemplate jdbc;

    public ResourceAreaResolver(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public UUID resolveDatasetAreaId(UUID datasetVersionId) {
        List<UUID> rows = jdbc.query(
                "SELECT area_id FROM dataset_version WHERE id = ?",
                (rs, rowNum) -> rs.getObject("area_id", UUID.class),
                datasetVersionId
        );
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset not found");
        }
        return rows.getFirst();
    }

    public UUID resolveImportJobAreaId(UUID jobId) {
        List<UUID> rows = jdbc.query("""
                SELECT d.area_id
                FROM import_job j
                JOIN dataset_version d ON d.id = j.dataset_version_id
                WHERE j.id = ?
                """,
                (rs, rowNum) -> rs.getObject("area_id", UUID.class),
                jobId
        );
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Import not found");
        }
        return rows.getFirst();
    }

    public List<StudyAreaSummary> listAllStudyAreas() {
        return jdbc.query(
                "SELECT id, name FROM study_area ORDER BY name ASC",
                (rs, rowNum) -> new StudyAreaSummary(
                        rs.getObject("id", UUID.class),
                        rs.getString("name")
                )
        );
    }
}
