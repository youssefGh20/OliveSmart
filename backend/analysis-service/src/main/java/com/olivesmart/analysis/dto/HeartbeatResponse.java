package com.olivesmart.analysis.dto;

import java.time.Instant;
import java.util.UUID;

public record HeartbeatResponse(
        UUID runId,
        UUID attemptId,
        Instant leaseExpiresAt,
        int progress
) {}
