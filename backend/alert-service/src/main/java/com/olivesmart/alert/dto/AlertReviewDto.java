package com.olivesmart.alert.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

public record AlertReviewDto(
        UUID id,
        UUID reviewerId,
        String verdict,
        LocalDate inspectedAt,
        String comment,
        String evidenceRef,
        Instant createdAt
) {}
