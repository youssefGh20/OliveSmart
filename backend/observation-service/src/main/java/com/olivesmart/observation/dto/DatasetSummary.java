package com.olivesmart.observation.dto;

import java.util.UUID;

public record DatasetSummary(UUID id, UUID areaId, String status, long rows,
        long validRows, long pixels, Integer fromYear, Integer toYear, String sha256) {}
