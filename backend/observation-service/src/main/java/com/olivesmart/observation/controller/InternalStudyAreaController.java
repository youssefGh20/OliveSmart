package com.olivesmart.observation.controller;

import com.olivesmart.observation.dto.StudyAreaSummary;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/**
 * Minimal read-only internal endpoint used by Auth Service to verify study-area existence
 * before granting study-area access to users. Protected by OAuth2 scope area:read.
 */
@RestController
@RequestMapping("/internal/areas")
@PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_area:read')")
public class InternalStudyAreaController {

    private final JdbcTemplate jdbc;

    public InternalStudyAreaController(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/{areaId}")
    public StudyAreaSummary getArea(@PathVariable("areaId") UUID areaId) {
        List<StudyAreaSummary> rows = jdbc.query(
                "SELECT id, name FROM study_area WHERE id = ?",
                (rs, rowNum) -> new StudyAreaSummary(
                        rs.getObject("id", UUID.class),
                        rs.getString("name")
                ),
                areaId
        );
        if (rows.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Study area not found");
        }
        return rows.getFirst();
    }
}
