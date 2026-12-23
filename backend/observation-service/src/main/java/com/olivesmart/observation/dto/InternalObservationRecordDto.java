package com.olivesmart.observation.dto;

import java.time.LocalDate;
import java.util.UUID;

public record InternalObservationRecordDto(
        UUID pixelId,
        String sourcePixelId,
        double longitude,
        double latitude,
        Float altitudeM,
        int year,
        int week,
        LocalDate weekStart,
        LocalDate sceneDate,
        Float ndvi,
        Float ndre,
        Float ndwi,
        Float savi,
        Short qaScl,
        Short qaValid,
        Float sceneCloud,
        boolean valid
) {}
