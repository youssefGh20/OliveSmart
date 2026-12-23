package com.olivesmart.auth.security;

import com.olivesmart.auth.config.AuthProperties;
import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.UserEntity;
import com.olivesmart.auth.repository.UserRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.endpoint.OidcParameterNames;
import org.springframework.security.oauth2.server.authorization.OAuth2TokenType;
import org.springframework.security.oauth2.server.authorization.token.JwtEncodingContext;
import org.springframework.security.oauth2.server.authorization.token.OAuth2TokenCustomizer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Populates OliveSmart standard claims (sub=user UUID, aud, roles, token_kind) on
 * RS256 JWT access tokens and OIDC ID tokens while enforcing active account status.
 */
@Component
public class OliveJwtTokenCustomizer implements OAuth2TokenCustomizer<JwtEncodingContext> {

    private final UserRepository userRepository;
    private final AuthProperties properties;

    public OliveJwtTokenCustomizer(UserRepository userRepository, AuthProperties properties) {
        this.userRepository = userRepository;
        this.properties = properties;
    }

    @Override
    public void customize(JwtEncodingContext context) {
        String tokenType = context.getTokenType().getValue();

        if (OAuth2TokenType.ACCESS_TOKEN.getValue().equals(tokenType)) {
            if (AuthorizationGrantType.CLIENT_CREDENTIALS.equals(context.getAuthorizationGrantType())) {
                // Use mutable ArrayList so JdbcOAuth2AuthorizationService (Jackson 3 allowlist) deserializes cleanly.
                context.getClaims()
                        .audience(new ArrayList<>(List.of(properties.internalAudience())))
                        .claim(JwtDecoderFactory.CLAIM_TOKEN_KIND, JwtDecoderFactory.TOKEN_KIND_SERVICE);
                return;
            }

            UserEntity user = loadActiveHumanUser(context.getPrincipal().getName());
            List<String> roles = sortedRoles(user);

            context.getClaims()
                    .subject(user.getId().toString())
                    .audience(new ArrayList<>(List.of(properties.userAudience())))
                    .claim(JwtDecoderFactory.CLAIM_TOKEN_KIND, JwtDecoderFactory.TOKEN_KIND_USER)
                    .claim("roles", roles);
            return;
        }

        if (OidcParameterNames.ID_TOKEN.equals(tokenType)) {
            UserEntity user = loadActiveHumanUser(context.getPrincipal().getName());
            List<String> roles = sortedRoles(user);
            Set<String> scopes = context.getAuthorizedScopes();

            context.getClaims()
                    .subject(user.getId().toString())
                    .claim(JwtDecoderFactory.CLAIM_TOKEN_KIND, JwtDecoderFactory.TOKEN_KIND_USER)
                    .claim("roles", roles);

            if (scopes.contains(OidcScopes.EMAIL)) {
                context.getClaims().claim("email", user.getEmail());
            }
            if (scopes.contains(OidcScopes.PROFILE)) {
                context.getClaims()
                        .claim("given_name", user.getFirstName())
                        .claim("family_name", user.getLastName())
                        .claim("name", user.getFirstName() + " " + user.getLastName());
            }
        }
    }

    private UserEntity loadActiveHumanUser(String principalName) {
        UUID userId;
        try {
            userId = UUID.fromString(principalName);
        } catch (IllegalArgumentException ex) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, "Invalid user principal", null));
        }

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new OAuth2AuthenticationException(
                        new OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, "User account unavailable", null)));

        if (!user.isEnabled()) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.ACCESS_DENIED, "User account is disabled", null));
        }
        return user;
    }

    private static List<String> sortedRoles(UserEntity user) {
        return user.getRoles().stream()
                .map(RoleEntity::getName)
                .map(Enum::name)
                .sorted()
                .collect(Collectors.toCollection(ArrayList::new));
    }
}
