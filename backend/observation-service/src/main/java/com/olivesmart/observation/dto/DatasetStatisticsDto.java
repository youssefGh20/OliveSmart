package com.olivesmart.observation.dto;

import java.util.List;
import java.util.UUID;

public record DatasetStatisticsDto(
        UUID datasetVersion,
        UUID areaId,
        String status,
        int fromYear,
        int toYear,
        long pixels,
        long expectedObservations,
        long observations,
        long validObservations,
        long invalidObservations,
        long missingObservations,
        Double validRatePercent,
        Double coverageRatePercent,
        long acquisitionLogRows,
        long weatherDays,
        List<YearStatistics> yearly
) {
    public record YearStatistics(
            int year,
            long expectedObservations,
            long observations,
            long validObservations,
            long invalidObservations,
            long missingObservations,
            Double validRatePercent,
            Double meanNdvi
    ) {}
}
