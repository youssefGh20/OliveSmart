package com.olivesmart.observation.service;

import com.olivesmart.observation.dto.ObservationDto;
import com.olivesmart.observation.dto.SeriesPage;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Service
public class PixelQueryService {

    private final JdbcTemplate jdbc;

    public PixelQueryService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public SeriesPage getSeries(
            UUID pixelId,
            UUID datasetVersion,
            int fromYear,
            int toYear,
            int cursor,
            int limit
    ) {

        if (fromYear < 1900 || toYear > 2100
                || fromYear > toYear
                || limit < 1 || limit > 500
                || cursor < 0) {

            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Invalid years, cursor or limit"
            );
        }

        List<UUID> sourceIds = jdbc.query("""
            SELECT COALESCE(d.parent_dataset_version_id, d.id) AS obs_source_id
            FROM dataset_version d
            JOIN pixel p ON p.area_id = d.area_id
            WHERE d.id = ?
              AND d.status = 'READY'
              AND p.id = ?
            """,
            (rs, rowNum) -> rs.getObject("obs_source_id", UUID.class),
            datasetVersion, pixelId);

        if (sourceIds.isEmpty()) {
            throw new ResponseStatusException(
                    HttpStatus.NOT_FOUND,
                    "Ready dataset or pixel not found"
            );
        }
        UUID obsSourceId = sourceIds.getFirst();

        List<ObservationDto> observations = jdbc.query("""
            SELECT year, week, week_start, scene_date,
                   ndvi, ndre, ndwi, savi, valid
            FROM observation_ml
            WHERE pixel_id = ?
              AND dataset_version_id = ?
              AND year BETWEEN ? AND ?
              AND (year * 100 + week) > ?
            ORDER BY year, week
            LIMIT ?
            """,
                (rs, rowNum) -> new ObservationDto(
                        rs.getInt("year"),
                        rs.getInt("week"),
                        rs.getObject("week_start", LocalDate.class),
                        rs.getObject("scene_date", LocalDate.class),
                        rs.getObject("ndvi", Float.class),
                        rs.getObject("ndre", Float.class),
                        rs.getObject("ndwi", Float.class),
                        rs.getObject("savi", Float.class),
                        rs.getBoolean("valid")
                ),
                pixelId,
                obsSourceId,
                fromYear,
                toYear,
                cursor,
                limit + 1
        );

        Integer nextCursor = null;

        if (observations.size() > limit) {
            observations = observations.subList(0, limit);

            ObservationDto last = observations.getLast();

            nextCursor = last.year() * 100 + last.week();
        }

        return new SeriesPage(observations, nextCursor);
    }
}