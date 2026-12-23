package com.olivesmart.observation.dto;

import java.util.List;
import java.util.UUID;

public record InternalObservationPageDto(
        UUID datasetVersion,
        int fromYear,
        int toYear,
        int count,
        ObservationCursor nextCursor,
        List<InternalObservationRecordDto> items
) {
    public record ObservationCursor(
            UUID pixelId,
            int year,
            int week
    ) {}
}
