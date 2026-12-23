package com.olivesmart.observation.dto;

import java.util.List;

public record SeriesPage(
        List<ObservationDto> items,
        Integer nextCursor
) {
}