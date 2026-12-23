package com.olivesmart.observation.security;

import com.olivesmart.observation.client.AuthAccessClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Enforces live study-area grants and additive business role policies against Auth Service.
 * Never trusts frontend-supplied userId/roles; always extracts user UUID from the validated JWT.
 * ADMIN does NOT bypass study-area grants.
 */
@Service
public class AreaAccessService {

    private static final Set<String> READ_ROLES = Set.of("ADMIN", "AGRONOME", "LECTEUR");
    private static final String IMPORT_ROLE = "AGRONOME";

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
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid authenticated user identifier");
        }
    }

    public void requireAreaRead(Authentication authentication, UUID areaId) {
        UUID userId = extractUserId(authentication);
        AuthAccessClient.AccessDecision decision = authAccessClient.checkAccess(userId, areaId);
        if (!decision.allowed() || !hasAnyRole(decision.roles(), READ_ROLES)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Access to requested study area is denied");
        }
    }

    public void requireAreaImport(Authentication authentication, UUID areaId) {
        UUID userId = extractUserId(authentication);
        AuthAccessClient.AccessDecision decision = authAccessClient.checkAccess(userId, areaId);
        if (!decision.allowed() || !decision.roles().contains(IMPORT_ROLE)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Import permission for requested study area is denied");
        }
    }

    public Set<UUID> filterAuthorizedAreasForRead(Authentication authentication, Collection<UUID> candidateAreaIds) {
        UUID userId = extractUserId(authentication);
        Set<UUID> allowed = new LinkedHashSet<>();
        for (UUID areaId : candidateAreaIds) {
            AuthAccessClient.AccessDecision decision = authAccessClient.checkAccess(userId, areaId);
            if (decision.allowed() && hasAnyRole(decision.roles(), READ_ROLES)) {
                allowed.add(areaId);
            }
        }
        return allowed;
    }

    private static boolean hasAnyRole(Set<String> userRoles, Set<String> required) {
        for (String role : userRoles) {
            if (required.contains(role)) {
                return true;
            }
        }
        return false;
    }
}
