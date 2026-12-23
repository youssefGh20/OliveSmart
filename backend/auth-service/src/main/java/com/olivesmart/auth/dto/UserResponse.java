package com.olivesmart.auth.dto;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Sanitized user DTO exposed by REST endpoints. Never includes password hashes.
 */
public record UserResponse(
        UUID id,
        String firstName,
        String lastName,
        String email,
        boolean enabled,
        List<String> roles,
        List<UUID> areaIds,
        Instant createdAt,
        Instant updatedAt
) {}
