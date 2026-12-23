package com.olivesmart.observation.dto;

import java.time.LocalDate;

public record ObservationDto(
        int year,
        int week,
        LocalDate weekStart,
        LocalDate sceneDate,
        Float ndvi,
        Float ndre,
        Float ndwi,
        Float savi,
        boolean valid
) {
}