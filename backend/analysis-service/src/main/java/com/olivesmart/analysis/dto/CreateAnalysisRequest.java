package com.olivesmart.analysis.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record CreateAnalysisRequest(
        @NotNull(message = "areaId is required")
        UUID areaId,

        @NotNull(message = "datasetVersion is required")
        UUID datasetVersion,

        @NotBlank(message = "modelVersion is required")
        @Size(max = 64, message = "modelVersion must be at most 64 characters")
        String modelVersion,

        @NotNull(message = "fromYear is required")
        @Min(value = 1900, message = "fromYear must be >= 1900")
        @Max(value = 2100, message = "fromYear must be <= 2100")
        Integer fromYear,

        @NotNull(message = "fromWeek is required")
        @Min(value = 1, message = "fromWeek must be between 1 and 52")
        @Max(value = 52, message = "fromWeek must be between 1 and 52")
        Integer fromWeek,

        @NotNull(message = "toYear is required")
        @Min(value = 1900, message = "toYear must be >= 1900")
        @Max(value = 2100, message = "toYear must be <= 2100")
        Integer toYear,

        @NotNull(message = "toWeek is required")
        @Min(value = 1, message = "toWeek must be between 1 and 52")
        @Max(value = 52, message = "toWeek must be between 1 and 52")
        Integer toWeek
) {}
