package com.olivesmart.analysis.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record PixelTimelineResponse(
        UUID analysisId,
        UUID pixelId,
        int count,
        List<PixelWeekPoint> points
) {
    public record PixelWeekPoint(
            int year,
            int week,
            LocalDate weekStart,
            double longitude,
            double latitude,
            boolean evaluable,
            String abstentionReason,
            Integer consensus,
            String priority,
            List<DetectorScoreDto> scores,
            List<PredictorValueDto> predictions
    ) {}
}
