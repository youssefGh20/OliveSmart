package com.olivesmart.analysis.security;

import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import java.security.interfaces.RSAPublicKey;
import java.time.Duration;
import java.util.List;

public final class AnalysisJwtValidators {

    private AnalysisJwtValidators() {}

    public static JwtDecoder humanJwtDecoder(String jwkSetUri, String issuer, String expectedAudience) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(humanValidator(issuer, expectedAudience));
        return decoder;
    }

    public static JwtDecoder internalJwtDecoder(String jwkSetUri, String issuer, String expectedAudience) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(jwkSetUri)
                .jwsAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(internalValidator(issuer, expectedAudience));
        return decoder;
    }

    public static JwtDecoder humanJwtDecoderForPublicKey(RSAPublicKey key, String issuer, String expectedAudience) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(key)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(humanValidator(issuer, expectedAudience));
        return decoder;
    }

    public static JwtDecoder internalJwtDecoderForPublicKey(RSAPublicKey key, String issuer, String expectedAudience) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(key)
                .signatureAlgorithm(SignatureAlgorithm.RS256)
                .build();
        decoder.setJwtValidator(internalValidator(issuer, expectedAudience));
        return decoder;
    }

    public static OAuth2TokenValidator<Jwt> humanValidator(String issuer, String expectedAudience) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtTimestampValidator(Duration.ofSeconds(5)),
                audienceValidator(expectedAudience),
                tokenKindValidator(OliveJwtAuthenticationConverter.TOKEN_KIND_USER),
                rejectIdTokenValidator()
        );
    }

    public static OAuth2TokenValidator<Jwt> internalValidator(String issuer, String expectedAudience) {
        return new DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer),
                new JwtTimestampValidator(Duration.ofSeconds(5)),
                audienceValidator(expectedAudience),
                tokenKindValidator(OliveJwtAuthenticationConverter.TOKEN_KIND_SERVICE)
        );
    }

    private static OAuth2TokenValidator<Jwt> audienceValidator(String expectedAudience) {
        OAuth2Error error = new OAuth2Error("invalid_token", "Required audience missing", null);
        return jwt -> {
            List<String> aud = jwt.getAudience();
            return (aud != null && aud.contains(expectedAudience))
                    ? OAuth2TokenValidatorResult.success()
                    : OAuth2TokenValidatorResult.failure(error);
        };
    }

    private static OAuth2TokenValidator<Jwt> tokenKindValidator(String expectedKind) {
        OAuth2Error error = new OAuth2Error("invalid_token", "Invalid token kind for this endpoint", null);
        return jwt -> expectedKind.equals(jwt.getClaimAsString(OliveJwtAuthenticationConverter.CLAIM_TOKEN_KIND))
                ? OAuth2TokenValidatorResult.success()
                : OAuth2TokenValidatorResult.failure(error);
    }

    private static OAuth2TokenValidator<Jwt> rejectIdTokenValidator() {
        OAuth2Error error = new OAuth2Error("invalid_token", "ID tokens are not accepted as API access tokens", null);
        return jwt -> {
            if (jwt.hasClaim("nonce") || jwt.hasClaim("azp") || jwt.hasClaim("at_hash")) {
                return OAuth2TokenValidatorResult.failure(error);
            }
            if (!jwt.hasClaim("scope") && !jwt.hasClaim("scp")) {
                return OAuth2TokenValidatorResult.failure(error);
            }
            return OAuth2TokenValidatorResult.success();
        };
    }
}
