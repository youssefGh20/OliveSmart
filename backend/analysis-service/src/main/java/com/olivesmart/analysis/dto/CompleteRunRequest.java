package com.olivesmart.analysis.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.List;
import java.util.UUID;

public record CompleteRunRequest(
        @NotNull(message = "attemptId is required")
        UUID attemptId,

        @NotNull(message = "leaseToken is required")
        UUID leaseToken,

        @Min(value = 0, message = "expectedBatchCount must be >= 0")
        int expectedBatchCount,

        @Min(value = 0, message = "expectedRecordCount must be >= 0")
        long expectedRecordCount,

        List<MetricDto> metrics
) {}
