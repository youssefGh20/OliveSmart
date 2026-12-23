package com.olivesmart.observation.client;

import java.util.Set;
import java.util.UUID;

/**
 * Queries Auth Service GET /internal/access?userId=...&areaId=... using a technical
 * client_credentials token with scope access:read.
 */
public interface AuthAccessClient {

    record AccessDecision(boolean allowed, Set<String> roles) {
        public AccessDecision {
            roles = roles == null ? Set.of() : Set.copyOf(roles);
        }
    }

    AccessDecision checkAccess(UUID userId, UUID areaId);
}
