package com.olivesmart.observation.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Reuses Auth Service's JWT claim conventions (token_kind, roles, scope) while strictly
 * isolating human ROLE_* authorities from technical service SCOPE_* authorities.
 */
public class OliveJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    public static final String CLAIM_TOKEN_KIND = "token_kind";
    public static final String TOKEN_KIND_USER = "user";
    public static final String TOKEN_KIND_SERVICE = "service";
    public static final String AUTHORITY_HUMAN_TOKEN = "TOKEN_KIND_USER";
    public static final String AUTHORITY_SERVICE_TOKEN = "TOKEN_KIND_SERVICE";

    private static final Set<String> KNOWN_ROLES = Set.of("ADMIN", "AGRONOME", "LECTEUR");

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        String tokenKind = jwt.getClaimAsString(CLAIM_TOKEN_KIND);

        extractScopes(jwt).forEach(scope -> authorities.add(new SimpleGrantedAuthority("SCOPE_" + scope)));

        if (TOKEN_KIND_USER.equals(tokenKind)) {
            authorities.add(new SimpleGrantedAuthority(AUTHORITY_HUMAN_TOKEN));
            List<String> roles = jwt.getClaimAsStringList("roles");
            if (roles != null) {
                for (String rawRole : roles) {
                    if (rawRole == null || rawRole.isBlank()) continue;
                    String normalized = rawRole.trim().toUpperCase(Locale.ROOT);
                    if (normalized.startsWith("ROLE_")) {
                        normalized = normalized.substring("ROLE_".length());
                    }
                    if (KNOWN_ROLES.contains(normalized)) {
                        authorities.add(new SimpleGrantedAuthority("ROLE_" + normalized));
                    }
                }
            }
        } else if (TOKEN_KIND_SERVICE.equals(tokenKind)) {
            // Technical tokens never receive human ROLE_* authorities.
            authorities.add(new SimpleGrantedAuthority(AUTHORITY_SERVICE_TOKEN));
        }

        return new JwtAuthenticationToken(jwt, authorities, jwt.getSubject());
    }

    private static Collection<String> extractScopes(Jwt jwt) {
        Object scopeClaim = jwt.getClaims().get("scope");
        if (scopeClaim instanceof String scopeString && !scopeString.isBlank()) {
            return List.of(scopeString.trim().split("\\s+"));
        }
        if (scopeClaim instanceof Collection<?> list) {
            return list.stream().map(Object::toString).toList();
        }
        Object scpClaim = jwt.getClaims().get("scp");
        if (scpClaim instanceof Collection<?> list) {
            return list.stream().map(Object::toString).toList();
        }
        return List.of();
    }
}
