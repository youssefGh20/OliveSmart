package com.olivesmart.auth.entity;

import java.util.Locale;

/**
 * Fixed OliveSmart business roles mapped explicitly to Spring Security ROLE_* authorities.
 */
public enum RoleName {
    ADMIN,
    AGRONOME,
    LECTEUR;

    public String toAuthority() {
        return "ROLE_" + name();
    }

    public static RoleName fromString(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("Role name must not be blank");
        }
        String normalized = value.trim().toUpperCase(Locale.ROOT);
        if (normalized.startsWith("ROLE_")) {
            normalized = normalized.substring("ROLE_".length());
        }
        return RoleName.valueOf(normalized);
    }
}
