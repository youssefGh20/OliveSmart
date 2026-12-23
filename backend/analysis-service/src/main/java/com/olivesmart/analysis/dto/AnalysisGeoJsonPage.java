package com.olivesmart.analysis.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public record AnalysisGeoJsonPage(
        String type,
        UUID analysisId,
        UUID datasetVersion,
        int year,
        int week,
        LocalDate weekStart,
        int count,
        UUID nextCursor,
        List<Feature> features
) {
    public record Feature(
            String type,
            UUID id,
            Geometry geometry,
            Properties properties
    ) {}

    public record Geometry(
            String type,
            List<Double> coordinates
    ) {}

    public record Properties(
            UUID pixelId,
            boolean evaluable,
            String abstentionReason,
            Integer consensus,
            String priority,
            Map<String, DetectorScoreDto> scores,
            Map<String, PredictorValueDto> predictions
    ) {}
}
