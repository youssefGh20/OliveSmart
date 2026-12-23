package com.olivesmart.observation.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record InternalWeatherResponseDto(
        UUID datasetVersion,
        UUID areaId,
        boolean available,
        int count,
        LocalDate fromDate,
        LocalDate toDate,
        List<WeatherDailyDto> items
) {}
