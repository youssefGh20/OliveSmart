package com.olivesmart.alert.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Aggregated alert counts grouped by status for an authorized study area,
 * optionally scoped to a specific analysis run and/or date range.
 */
public record AlertStatsDto(
        UUID areaId,
        UUID runId,
        LocalDate from,
        LocalDate to,
        long total,
        long open,
        long confirmed,
        long rejected,
        long indeterminate
) {
}
