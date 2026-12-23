package com.olivesmart.analysis.dto;

import java.time.Instant;
import java.util.UUID;

public record AnalysisRunResponse(
        UUID id,
        UUID areaId,
        UUID datasetVersion,
        String modelVersion,
        UUID modelManifestId,
        String manifestChecksum,
        UUID requestedBy,
        int fromYear,
        int fromWeek,
        int toYear,
        int toWeek,
        String status,
        int progress,
        int maxAttempts,
        String errorCode,
        String errorMessage,
        Instant createdAt,
        Instant startedAt,
        Instant completedAt
) {}
