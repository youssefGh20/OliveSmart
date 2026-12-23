package com.olivesmart.observation.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record InternalDatasetMetadataDto(
        UUID datasetVersion,
        UUID areaId,
        String status,
        int fromYear,
        int toYear,
        List<Integer> availableYears,
        long pixels,
        long observations,
        long validObservations,
        long invalidObservations,
        String sha256,
        UUID parentDatasetVersionId,
        WeatherAvailability weather,
        Instant createdAt,
        Instant readyAt
) {
    public record WeatherAvailability(
            boolean available,
            long days,
            LocalDate fromDate,
            LocalDate toDate,
            List<String> sources,
            String weatherSha256
    ) {}
}
