package com.olivesmart.analysis.client;

import java.util.Set;
import java.util.UUID;

public interface AuthAccessClient {

    record AccessDecision(boolean allowed, Set<String> roles) {
        public AccessDecision {
            roles = roles == null ? Set.of() : Set.copyOf(roles);
        }
    }

    AccessDecision checkAccess(UUID userId, UUID areaId);
}
