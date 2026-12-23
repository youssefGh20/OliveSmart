package com.olivesmart.alert.security;

import com.olivesmart.alert.client.AuthAccessClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Set;
import java.util.UUID;

/**
 * Enforces live study-area grants and role rules via Auth Service GET /internal/access.
 * - ADMIN, AGRONOME, LECTEUR can read alerts only for granted areas (ADMIN does NOT bypass grants).
 * - Only AGRONOME can review alerts within granted areas.
 * - Fails closed with 503 if Auth Service is unreachable.
 */
@Service
public class AreaAccessService {

    private static final Set<String> READ_ROLES = Set.of("ADMIN", "AGRONOME", "LECTEUR");
    private static final String REVIEW_ROLE = "AGRONOME";

    private final AuthAccessClient authAccessClient;

    public AreaAccessService(AuthAccessClient authAccessClient) {
        this.authAccessClient = authAccessClient;
    }

    public UUID extractUserId(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || authentication.getName() == null) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Authentication required");
        }
        try {
            return UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid user identifier in token");
        }
    }

    public UUID requireAreaRead(Authentication authentication, UUID areaId) {
        UUID userId = extractUserId(authentication);
        AuthAccessClient.AccessDecision decision = authAccessClient.checkAccess(userId, areaId);
        if (!decision.allowed() || !hasAnyRole(decision.roles(), READ_ROLES)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access to requested study area is denied");
        }
        return userId;
    }

    public UUID requireAreaReview(Authentication authentication, UUID areaId) {
        UUID userId = extractUserId(authentication);
        AuthAccessClient.AccessDecision decision = authAccessClient.checkAccess(userId, areaId);
        if (!decision.allowed() || !decision.roles().contains(REVIEW_ROLE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Alert review permission for study area is denied");
        }
        return userId;
    }

    private static boolean hasAnyRole(Set<String> userRoles, Set<String> required) {
        for (String role : userRoles) {
            if (required.contains(role)) return true;
        }
        return false;
    }
}
