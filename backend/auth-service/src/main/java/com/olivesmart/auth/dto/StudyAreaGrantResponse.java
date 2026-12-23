package com.olivesmart.auth.dto;

import java.time.Instant;
import java.util.UUID;

public record StudyAreaGrantResponse(
        UUID id,
        UUID userId,
        UUID areaId,
        Instant createdAt
) {}
