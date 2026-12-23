package com.olivesmart.analysis.dto;

import java.time.Instant;
import java.util.UUID;

public record ClaimRunResponse(
        UUID runId,
        UUID attemptId,
        int attemptNumber,
        UUID leaseToken,
        Instant leaseExpiresAt,
        UUID areaId,
        UUID datasetVersion,
        String modelVersion,
        String manifestChecksum,
        int fromYear,
        int fromWeek,
        int toYear,
        int toWeek
) {}
