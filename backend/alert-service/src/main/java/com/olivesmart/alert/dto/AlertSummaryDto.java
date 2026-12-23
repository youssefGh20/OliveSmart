package com.olivesmart.alert.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record AlertSummaryDto(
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
        Instant createdAt
) {}
