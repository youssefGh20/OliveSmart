package com.olivesmart.analysis.security;

import com.olivesmart.analysis.client.AuthAccessClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Enforces study-area grants and additive role rules via Auth Service /internal/access.
 * ADMIN does NOT bypass study-area grants. Fails closed (503) when Auth Service is unreachable.
 */
@Service
public class AreaAccessService {

    private static final Set<String> READ_ROLES = Set.of("ADMIN", "AGRONOME", "LECTEUR");
    private static final String ANALYZE_ROLE = "AGRONOME";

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

    public void requireAreaRead(Authentication authentication, UUID areaId) {
        UUID userId = extractUserId(authentication);
        AuthAccessClient.AccessDecision decision = authAccessClient.checkAccess(userId, areaId);
        if (!decision.allowed() || !hasAnyRole(decision.roles(), READ_ROLES)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access to requested study area is denied");
        }
    }

    public void requireAreaAnalyze(Authentication authentication, UUID areaId) {
        UUID userId = extractUserId(authentication);
        AuthAccessClient.AccessDecision decision = authAccessClient.checkAccess(userId, areaId);
        if (!decision.allowed() || !decision.roles().contains(ANALYZE_ROLE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Analysis permission for study area is denied");
        }
    }

    public Set<UUID> filterAuthorizedAreasForRead(Authentication authentication, Collection<UUID> candidateAreas) {
        UUID userId = extractUserId(authentication);
        Set<UUID> allowed = new LinkedHashSet<>();
        for (UUID areaId : candidateAreas) {
            AuthAccessClient.AccessDecision decision = authAccessClient.checkAccess(userId, areaId);
            if (decision.allowed() && hasAnyRole(decision.roles(), READ_ROLES)) {
                allowed.add(areaId);
            }
        }
        return allowed;
    }

    private static boolean hasAnyRole(Set<String> userRoles, Set<String> required) {
        for (String role : userRoles) {
            if (required.contains(role)) return true;
        }
        return false;
    }
}
