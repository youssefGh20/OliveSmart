package com.olivesmart.analysis.dto;

public record DetectorScoreDto(
        String modelId,
        Double score,
        Double threshold,
        Boolean flagged
) {}
