package com.olivesmart.observation.controller;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/observations")
public class ObservationController {

    private final JdbcTemplate jdbcTemplate;

    public ObservationController(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @GetMapping("/status")
    public Map<String, String> getStatus() {

        String postgisVersion = jdbcTemplate.queryForObject(
                "SELECT PostGIS_Version()",
                String.class
        );

        return Map.of(
                "service", "observation-service",
                "status", "running",
                "postgis", postgisVersion
        );
    }
}