package com.olivesmart.analysis.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record SubmitBatchRequest(
        @NotNull(message = "attemptId is required")
        UUID attemptId,

        @NotNull(message = "leaseToken is required")
        UUID leaseToken,

        @NotBlank(message = "checksum is required")
        String checksum,

        @Min(value = 0, message = "progress must be between 0 and 100")
        @Max(value = 100, message = "progress must be between 0 and 100")
        Integer progress,

        @NotNull(message = "records is required")
        @Valid
        List<PixelWeekBatchItem> records
) {
    public record PixelWeekBatchItem(
            @NotNull(message = "pixelId is required")
            UUID pixelId,

            @NotNull(message = "year is required")
            @Min(1900) @Max(2100)
            Integer year,

            @NotNull(message = "week is required")
            @Min(1) @Max(52)
            Integer week,

            LocalDate weekStart,

            @NotNull(message = "longitude is required")
            Double longitude,

            @NotNull(message = "latitude is required")
            Double latitude,

            boolean evaluable,
            String abstentionReason,
            Integer consensus,
            String priority,
            List<DetectorScoreDto> scores,
            List<PredictorValueDto> predictions
    ) {}
}
