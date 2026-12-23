package com.olivesmart.analysis.dto;

public record PredictorValueDto(
        String predictorId,
        Double ndviPredicted,
        Double ndviObserved
) {}
