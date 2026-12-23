package com.olivesmart.observation.dto;

import java.time.Instant;
import java.time.LocalDate;

public record WeatherDailyDto(
        LocalDate date,
        Float temperature2mMean,
        Float temperature2mMax,
        Float precipitationSum,
        Float et0FaoEvapotranspiration,
        String source,
        Instant availableAt
) {}
