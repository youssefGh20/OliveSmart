package com.olivesmart.gateway.security;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;

import java.util.List;

/**
 * Shared RS256 JWT validation rules for the API Gateway:
 * - Signature via Auth Service JWKS (RS256 only)
 * - Exact canonical issuer (iss)
 * - Expiration / not-before timestamps
 * - Audience includes olivesmart-api
 * - token_kind == "user" (strictly rejects ID tokens and technical service tokens)
 */
public final class GatewayJwtValidators {

    private GatewayJwtValidators() {
    }

    public static ReactiveJwtDecoder humanJwtDecoder(String jwkSetUri, String issuer, String requiredAudience) {
        NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder.withJwkSetUri(jwkSetUri)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(humanTokenValidator(issuer, requiredAudience));
        return decoder;
    }

    public static OAuth2TokenValidator<Jwt> humanTokenValidator(String issuer, String requiredAudience) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                audienceValidator(requiredAudience),
                humanTokenKindValidator()
        );
    }

    private static OAuth2TokenValidator<Jwt> audienceValidator(String expectedAudience) {
        return jwt -> {
            List<String> audiences = jwt.getAudience();
            if (audiences != null && audiences.contains(expectedAudience)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(new OAuth2Error(
                    "invalid_token",
                    "Required audience '" + expectedAudience + "' is missing",
                    null
            ));
        };
    }

    private static OAuth2TokenValidator<Jwt> humanTokenKindValidator() {
        return jwt -> {
            String tokenKind = jwt.getClaimAsString("token_kind");
            if (!"user".equals(tokenKind)) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error(
                        "invalid_token",
                        "Human user access token is required",
                        null
                ));
            }
            // Defensive check: OIDC ID tokens carry nonce/at_hash or lack token_kind=user
            if (jwt.getClaimAsString("nonce") != null) {
                return OAuth2TokenValidatorResult.failure(new OAuth2Error(
                        "invalid_token",
                        "OIDC ID tokens are not accepted as API access tokens",
                        null
                ));
            }
            return OAuth2TokenValidatorResult.success();
        };
    }
}
