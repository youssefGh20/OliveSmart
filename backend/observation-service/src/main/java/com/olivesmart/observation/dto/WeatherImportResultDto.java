package com.olivesmart.observation.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record WeatherImportResultDto(
        UUID datasetVersion,
        UUID parentDatasetVersion,
        UUID areaId,
        String status,
        String sha256,
        String weatherSha256,
        long weatherDays,
        LocalDate fromDate,
        LocalDate toDate,
        List<String> sources,
        boolean createdNewVersion
) {}
