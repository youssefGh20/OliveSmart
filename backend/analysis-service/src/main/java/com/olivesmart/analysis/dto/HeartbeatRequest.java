package com.olivesmart.analysis.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record HeartbeatRequest(
        @NotNull(message = "attemptId is required")
        UUID attemptId,

        @NotNull(message = "leaseToken is required")
        UUID leaseToken,

        @Min(value = 0, message = "progress must be between 0 and 100")
        @Max(value = 100, message = "progress must be between 0 and 100")
        Integer progress,

        Integer leaseSeconds
) {}
