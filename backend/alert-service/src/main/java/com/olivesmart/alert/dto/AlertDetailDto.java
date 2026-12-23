package com.olivesmart.alert.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record AlertDetailDto(
        UUID id,
        UUID runId,
        UUID areaId,
        UUID pixelId,
        LocalDate weekStart,
        double longitude,
        double latitude,
        String severity,
        String status,
        int revision,
        Instant createdAt,
        List<AlertReviewDto> reviews
) {}
