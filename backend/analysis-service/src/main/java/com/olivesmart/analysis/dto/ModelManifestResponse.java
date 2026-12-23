package com.olivesmart.analysis.dto;

import java.util.List;

public record ModelManifestResponse(
        String modelVersion,
        String manifestChecksum,
        String description,
        boolean requiresWeather,
        int minHistoryYears,
        List<String> detectorIds,
        List<String> predictorIds
) {}
