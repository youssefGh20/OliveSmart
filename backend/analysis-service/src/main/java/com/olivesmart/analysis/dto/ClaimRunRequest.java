package com.olivesmart.analysis.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ClaimRunRequest(
        @NotBlank(message = "workerId is required")
        @Size(max = 128, message = "workerId must be at most 128 characters")
        String workerId,

        Integer leaseSeconds
) {}
