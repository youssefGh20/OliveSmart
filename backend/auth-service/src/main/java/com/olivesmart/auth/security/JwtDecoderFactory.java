package com.olivesmart.auth.security;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.jwk.RSAKey;
import com.olivesmart.auth.config.AuthProperties;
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
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Builds RS256 JwtDecoders enforcing signature, timestamp, issuer, explicit audience,
 * and token_kind separation between human and internal service tokens.
 */
@Component
public class JwtDecoderFactory {

    public static final String CLAIM_TOKEN_KIND = "token_kind";
    public static final String TOKEN_KIND_USER = "user";
    public static final String TOKEN_KIND_SERVICE = "service";

    private final RSAKey signingRsaKey;
    private final AuthProperties properties;

    public JwtDecoderFactory(RSAKey signingRsaKey, AuthProperties properties) {
        this.signingRsaKey = signingRsaKey;
        this.properties = properties;
    }

    public JwtDecoder humanApiDecoder() {
        return buildDecoder(properties.userAudience(), TOKEN_KIND_USER);
    }

    public JwtDecoder internalServiceDecoder() {
        return buildDecoder(properties.internalAudience(), TOKEN_KIND_SERVICE);
    }

    private JwtDecoder buildDecoder(String expectedAudience, String expectedTokenKind) {
        try {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withPublicKey(signingRsaKey.toRSAPublicKey())
                    .signatureAlgorithm(SignatureAlgorithm.RS256)
                    .build();

            OAuth2TokenValidator<Jwt> defaultWithIssuer = JwtValidators.createDefaultWithIssuer(properties.issuer());
            OAuth2TokenValidator<Jwt> audienceValidator = audienceValidator(expectedAudience);
            OAuth2TokenValidator<Jwt> kindValidator = tokenKindValidator(expectedTokenKind);

            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                    defaultWithIssuer,
                    new JwtTimestampValidator(),
                    audienceValidator,
                    kindValidator
            ));
            return decoder;
        } catch (JOSEException ex) {
            throw new IllegalStateException("Unable to extract RSA public key for JWT validation", ex);
        }
    }

    public static OAuth2TokenValidator<Jwt> audienceValidator(String requiredAudience) {
        OAuth2Error error = new OAuth2Error("invalid_token", "Required audience is missing", null);
        return jwt -> {
            List<String> audiences = jwt.getAudience();
            if (audiences != null && audiences.contains(requiredAudience)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(error);
        };
    }

    public static OAuth2TokenValidator<Jwt> tokenKindValidator(String requiredKind) {
        OAuth2Error error = new OAuth2Error("invalid_token", "Token kind is not accepted for this endpoint", null);
        return jwt -> {
            String kind = jwt.getClaimAsString(CLAIM_TOKEN_KIND);
            if (requiredKind.equals(kind)) {
                return OAuth2TokenValidatorResult.success();
            }
            return OAuth2TokenValidatorResult.failure(error);
        };
    }
}
