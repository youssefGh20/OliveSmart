package com.olivesmart.analysis.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PriorityPageResponse(
        UUID analysisId,
        UUID areaId,
        UUID datasetVersion,
        String modelVersion,
        int count,
        String nextCursor,
        List<PriorityItemDto> items
) {
    public record PriorityItemDto(
            UUID pixelId,
            int year,
            int week,
            LocalDate weekStart,
            double longitude,
            double latitude,
            boolean evaluable,
            String abstentionReason,
            Integer consensus,
            String priority
    ) {}
}
