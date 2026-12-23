package com.olivesmart.alert.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record ReviewAlertRequest(
        @NotBlank(message = "verdict is required")
        String verdict,

        LocalDate inspectedAt,

        @NotBlank(message = "comment is required")
        @Size(max = 2000, message = "comment must be at most 2000 characters")
        String comment,

        @Size(max = 255, message = "evidenceRef must be at most 255 characters")
        String evidenceRef,

        @NotNull(message = "expectedRevision is required")
        @Min(value = 0, message = "expectedRevision must be >= 0")
        Integer expectedRevision
) {}
