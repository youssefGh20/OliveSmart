package com.olivesmart.auth.security;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

/**
 * Revokes persisted OAuth2 authorizations (including refresh tokens) when an account is
 * disabled, its roles change, credentials are replaced, or the user logs out.
 */
@Service
public class AuthorizationRevocationService {

    private final JdbcTemplate jdbcTemplate;

    public AuthorizationRevocationService(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Transactional
    public int revokeAllForUser(UUID userId) {
        return revokeAllForPrincipal(userId.toString());
    }

    @Transactional
    public int revokeAllForPrincipal(String principalName) {
        if (principalName == null || principalName.isBlank()) {
            return 0;
        }
        return jdbcTemplate.update(
                "DELETE FROM oauth2_authorization WHERE principal_name = ?",
                principalName
        );
    }
}
