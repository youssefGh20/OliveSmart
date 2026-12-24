package com.olivesmart.observation;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.olivesmart.observation.client.AuthAccessClient;
import com.olivesmart.observation.security.ObservationJwtValidators;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Shared test security configuration reused across observation-service MockMvc integration tests
 * so Spring TestContext caches a single WebApplicationContext and HikariCP pool instead of
 * spinning up duplicate full contexts per test class.
 */
@TestConfiguration
public class ObservationTestSecurityConfig {

    public static final String ISSUER = "http://127.0.0.1:8083";

    @Bean
    public RSAKey testRsaKey() throws Exception {
        return new RSAKeyGenerator(2048).keyID("test-obs-kid").generate();
    }

    @Bean("humanJwtDecoder")
    @Primary
    public JwtDecoder testHumanJwtDecoder(RSAKey testRsaKey) throws Exception {
        return ObservationJwtValidators.humanJwtDecoderForPublicKey(
                testRsaKey.toRSAPublicKey(), ISSUER, "olivesmart-api");
    }

    @Bean("internalJwtDecoder")
    @Primary
    public JwtDecoder testInternalJwtDecoder(RSAKey testRsaKey) throws Exception {
        return ObservationJwtValidators.internalJwtDecoderForPublicKey(
                testRsaKey.toRSAPublicKey(), ISSUER, "olivesmart-internal");
    }

    @Bean
    @Primary
    public StubAuthAccessClient stubAuthAccessClient() {
        return new StubAuthAccessClient();
    }

    public static String signHumanJwt(RSAKey key, UUID userId, List<String> roles) throws Exception {
        Instant now = Instant.now();
        return signJwt(key, ISSUER, "olivesmart-api", userId.toString(),
                "user", roles, "openid olivesmart.read olivesmart.write", null, now, now.plusSeconds(900));
    }

    public static String signServiceJwt(RSAKey key, String clientId, String scope) throws Exception {
        Instant now = Instant.now();
        return signJwt(key, ISSUER, "olivesmart-internal", clientId,
                "service", null, scope, null, now, now.plusSeconds(600));
    }

    public static String signJwt(
            RSAKey key, String issuer, String audience, String subject,
            String tokenKind, List<String> roles, String scope, String azp,
            Instant iat, Instant exp
    ) throws Exception {
        var builder = new com.nimbusds.jwt.JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .issueTime(Date.from(iat))
                .expirationTime(Date.from(exp))
                .claim("token_kind", tokenKind);
        if (roles != null) builder.claim("roles", roles);
        if (scope != null) builder.claim("scope", scope);
        if (azp != null) builder.claim("azp", azp);

        var jwt = new com.nimbusds.jwt.SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(),
                builder.build()
        );
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    public static final class StubAuthAccessClient implements AuthAccessClient {
        private final Map<String, Set<String>> grants = new HashMap<>();
        public boolean unavailable = false;

        public void reset() {
            grants.clear();
            unavailable = false;
        }

        public void grant(UUID userId, UUID areaId, Set<String> roles) {
            grants.put(userId + ":" + areaId, Set.copyOf(roles));
        }

        public void revoke(UUID userId, UUID areaId) {
            grants.remove(userId + ":" + areaId);
        }

        @Override
        public AccessDecision checkAccess(UUID userId, UUID areaId) {
            if (unavailable) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Auth Service unavailable");
            }
            Set<String> roles = grants.get(userId + ":" + areaId);
            if (roles == null) {
                return new AccessDecision(false, Set.of());
            }
            return new AccessDecision(true, roles);
        }
    }
}
