package com.olivesmart.alert.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Standard OliveSmart event envelope for analysis.completed.v1.
 * priorityCount is optional for backward compatibility with existing Phase 6 events;
 * when present, Alert Service strictly reconciles persisted distinct alerts against it.
 */
public record AnalysisCompletedEvent(
        UUID eventId,
        String eventType,
        String schemaVersion,
        Instant occurredAt,
        String correlationId,
        String producer,
        Payload payload
) {
    public record Payload(
            UUID runId,
            UUID areaId,
            UUID datasetVersion,
            String modelVersion,
            Long priorityCount
    ) {}
}
