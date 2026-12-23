package com.olivesmart.analysis.messaging;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

public record EventEnvelope(
        UUID eventId,
        String eventType,
        String schemaVersion,
        Instant occurredAt,
        String correlationId,
        String producer,
        Map<String, Object> payload
) {}
