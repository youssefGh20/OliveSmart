package com.olivesmart.auth.security;

import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.UserEntity;
import com.olivesmart.auth.repository.UserRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2ErrorCodes;
import org.springframework.security.oauth2.core.oidc.OidcScopes;
import org.springframework.security.oauth2.core.oidc.OidcUserInfo;
import org.springframework.security.oauth2.server.authorization.oidc.authentication.OidcUserInfoAuthenticationContext;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Returns OIDC /userinfo claims with the same stable User UUID sub claim as access and ID tokens.
 */
@Component
public class OliveOidcUserInfoMapper implements Function<OidcUserInfoAuthenticationContext, OidcUserInfo> {

    private final UserRepository userRepository;

    public OliveOidcUserInfoMapper(UserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public OidcUserInfo apply(OidcUserInfoAuthenticationContext context) {
        String principalName = context.getAuthorization().getPrincipalName();
        UUID userId;
        try {
            userId = UUID.fromString(principalName);
        } catch (IllegalArgumentException ex) {
            throw new OAuth2AuthenticationException(
                    new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "Invalid subject", null));
        }

        UserEntity user = userRepository.findById(userId)
                .filter(UserEntity::isEnabled)
                .orElseThrow(() -> new OAuth2AuthenticationException(
                        new OAuth2Error(OAuth2ErrorCodes.INVALID_TOKEN, "User account unavailable", null)));

        Set<String> scopes = context.getAccessToken().getScopes();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", user.getId().toString());
        claims.put("roles", user.getRoles().stream()
                .map(RoleEntity::getName)
                .map(Enum::name)
                .sorted()
                .toList());

        if (scopes.contains(OidcScopes.EMAIL)) {
            claims.put("email", user.getEmail());
        }
        if (scopes.contains(OidcScopes.PROFILE)) {
            claims.put("given_name", user.getFirstName());
            claims.put("family_name", user.getLastName());
            claims.put("name", user.getFirstName() + " " + user.getLastName());
        }
        return new OidcUserInfo(claims);
    }
}
