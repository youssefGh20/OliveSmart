package com.olivesmart.observation.dto;

import java.util.UUID;

public record ImportStatus(
        UUID id, UUID datasetVersionId, UUID areaId, String status,
        String datasetStatus, long rows, long validRows, long pixels,
        Integer fromYear, Integer toYear, String errorCode, String errorMessage) {
}
