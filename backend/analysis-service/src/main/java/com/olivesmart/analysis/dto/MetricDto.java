package com.olivesmart.analysis.dto;

public record MetricDto(
        String metricName,
        String modelId,
        String period,
        String split,
        Double value,
        long sampleCount
) {}
