package com.olivesmart.analysis.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record FailRunRequest(
        @NotNull(message = "attemptId is required")
        UUID attemptId,

        @NotNull(message = "leaseToken is required")
        UUID leaseToken,

        @NotBlank(message = "errorCode is required")
        @Size(max = 64, message = "errorCode must be at most 64 characters")
        String errorCode,

        @Size(max = 1000, message = "errorMessage must be at most 1000 characters")
        String errorMessage,

        boolean retryable
) {}
