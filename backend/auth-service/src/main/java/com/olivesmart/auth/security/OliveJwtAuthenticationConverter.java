package com.olivesmart.auth.security;

import com.olivesmart.auth.entity.RoleName;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Maps validated JWT claims to Spring Security authorities while strictly isolating
 * human business roles from machine service scopes.
 */
public class OliveJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    public static final String AUTHORITY_HUMAN_TOKEN = "TOKEN_KIND_USER";
    public static final String AUTHORITY_SERVICE_TOKEN = "TOKEN_KIND_SERVICE";

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        List<GrantedAuthority> authorities = new ArrayList<>();
        String tokenKind = jwt.getClaimAsString(JwtDecoderFactory.CLAIM_TOKEN_KIND);

        extractScopes(jwt).forEach(scope -> authorities.add(new SimpleGrantedAuthority("SCOPE_" + scope)));

        if (JwtDecoderFactory.TOKEN_KIND_USER.equals(tokenKind)) {
            authorities.add(new SimpleGrantedAuthority(AUTHORITY_HUMAN_TOKEN));
            List<String> roles = jwt.getClaimAsStringList("roles");
            if (roles != null) {
                for (String role : roles) {
                    try {
                        RoleName roleName = RoleName.fromString(role);
                        authorities.add(new SimpleGrantedAuthority(roleName.toAuthority()));
                    } catch (IllegalArgumentException ignored) {
                        // Ignore unknown role claims rather than granting unintended authorities.
                    }
                }
            }
        } else if (JwtDecoderFactory.TOKEN_KIND_SERVICE.equals(tokenKind)) {
            // Machine tokens never receive human ROLE_* authorities.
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
