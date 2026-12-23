package com.olivesmart.alert;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.olivesmart.alert.client.AnalysisPriorityClient;
import com.olivesmart.alert.client.AuthAccessClient;
import com.olivesmart.alert.config.AlertProperties;
import com.olivesmart.alert.security.AlertJwtValidators;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

@TestConfiguration
public class TestAlertSecuritySupport {

    public static final String TEST_ISSUER = "http://test-auth.olivesmart.local";

    @Bean
    public TestJwtFactory testJwtFactory() throws JOSEException {
        return new TestJwtFactory();
    }

    @Bean("humanJwtDecoder")
    @Primary
    public JwtDecoder testHumanJwtDecoder(TestJwtFactory factory, AlertProperties properties) throws JOSEException {
        return AlertJwtValidators.humanJwtDecoderForPublicKey(
                factory.rsaKey().toRSAPublicKey(), properties.authIssuer(), properties.userAudience());
    }

    @Bean
    @Primary
    public StubAuthAccessClient stubAuthAccessClient() {
        return new StubAuthAccessClient();
    }

    @Bean
    @Primary
    public StubAnalysisPriorityClient stubAnalysisPriorityClient() {
        return new StubAnalysisPriorityClient();
    }

    public static class TestJwtFactory {
        private final RSAKey rsaKey;
        private final RSASSASigner signer;

        public TestJwtFactory() throws JOSEException {
            this.rsaKey = new RSAKeyGenerator(2048).keyID("alert-test-kid").generate();
            this.signer = new RSASSASigner(this.rsaKey);
        }

        public RSAKey rsaKey() { return rsaKey; }

        public String userToken(UUID userId, List<String> roles) {
            return sign(new JWTClaimsSet.Builder()
                    .issuer(TEST_ISSUER)
                    .subject(userId.toString())
                    .audience("olivesmart-api")
                    .claim("token_kind", "user")
                    .claim("roles", roles)
                    .claim("scope", "openid olivesmart.read olivesmart.write")
                    .issueTime(Date.from(Instant.now()))
                    .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                    .build());
        }

        public String expiredUserToken(UUID userId, List<String> roles) {
            return sign(new JWTClaimsSet.Builder()
                    .issuer(TEST_ISSUER)
                    .subject(userId.toString())
                    .audience("olivesmart-api")
                    .claim("token_kind", "user")
                    .claim("roles", roles)
                    .claim("scope", "openid olivesmart.read")
                    .issueTime(Date.from(Instant.now().minusSeconds(600)))
                    .expirationTime(Date.from(Instant.now().minusSeconds(120)))
                    .build());
        }

        public String wrongAudienceUserToken(UUID userId, List<String> roles) {
            return sign(new JWTClaimsSet.Builder()
                    .issuer(TEST_ISSUER)
                    .subject(userId.toString())
                    .audience("wrong-audience")
                    .claim("token_kind", "user")
                    .claim("roles", roles)
                    .claim("scope", "openid olivesmart.read")
                    .issueTime(Date.from(Instant.now()))
                    .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                    .build());
        }

        public String idToken(UUID userId, List<String> roles) {
            return sign(new JWTClaimsSet.Builder()
                    .issuer(TEST_ISSUER)
                    .subject(userId.toString())
                    .audience("olivesmart-dev-public")
                    .claim("nonce", "n-123")
                    .claim("roles", roles)
                    .issueTime(Date.from(Instant.now()))
                    .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                    .build());
        }

        public String serviceToken(String clientId, String scopes) {
            return sign(new JWTClaimsSet.Builder()
                    .issuer(TEST_ISSUER)
                    .subject(clientId)
                    .audience("olivesmart-internal")
                    .claim("token_kind", "service")
                    .claim("scope", scopes)
                    .issueTime(Date.from(Instant.now()))
                    .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                    .build());
        }

        private String sign(JWTClaimsSet claims) {
            try {
                SignedJWT jwt = new SignedJWT(
                        new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(rsaKey.getKeyID()).build(),
                        claims);
                jwt.sign(signer);
                return jwt.serialize();
            } catch (JOSEException ex) {
                throw new IllegalStateException(ex);
            }
        }
    }

    public static class StubAuthAccessClient implements AuthAccessClient {
        private final Map<String, AccessDecision> grants = new ConcurrentHashMap<>();
        private volatile boolean unavailable = false;

        public void reset() {
            grants.clear();
            unavailable = false;
        }

        public void grant(UUID userId, UUID areaId, Set<String> roles) {
            grants.put(userId + "|" + areaId, new AccessDecision(true, roles));
        }

        public void deny(UUID userId, UUID areaId) {
            grants.put(userId + "|" + areaId, new AccessDecision(false, Set.of()));
        }

        public void setUnavailable(boolean unavailable) {
            this.unavailable = unavailable;
        }

        @Override
        public AccessDecision checkAccess(UUID userId, UUID areaId) {
            if (unavailable) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Authorization service unavailable");
            }
            return grants.getOrDefault(userId + "|" + areaId, new AccessDecision(false, Set.of()));
        }
    }

    public static class StubAnalysisPriorityClient implements AnalysisPriorityClient {
        private final Map<String, PriorityPage> pagesByKey = new ConcurrentHashMap<>();
        private final Set<UUID> nonCompletedRuns = ConcurrentHashMap.newKeySet();
        private final Map<String, AtomicInteger> failCountRemaining = new ConcurrentHashMap<>();
        private final AtomicInteger totalFetches = new AtomicInteger(0);

        public void reset() {
            pagesByKey.clear();
            nonCompletedRuns.clear();
            failCountRemaining.clear();
            totalFetches.set(0);
        }

        public void registerPage(UUID runId, String cursor, PriorityPage page) {
            pagesByKey.put(pageKey(runId, cursor), page);
        }

        public void markNonCompleted(UUID runId) {
            nonCompletedRuns.add(runId);
        }

        public void failOnceOnCursor(UUID runId, String cursor) {
            failCountRemaining.put(pageKey(runId, cursor), new AtomicInteger(1));
        }

        public int getTotalFetches() {
            return totalFetches.get();
        }

        @Override
        public PriorityPage fetchPriorities(UUID runId, String cursor, int limit) {
            totalFetches.incrementAndGet();
            if (nonCompletedRuns.contains(runId)) {
                throw new NonCompletedAnalysisException("Run " + runId + " is not COMPLETED");
            }
            String key = pageKey(runId, cursor);
            AtomicInteger rem = failCountRemaining.get(key);
            if (rem != null && rem.getAndDecrement() > 0) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Simulated downstream failure");
            }
            PriorityPage page = pagesByKey.get(key);
            if (page == null) {
                throw new IllegalStateException("No stub page registered for " + key);
            }
            return page;
        }

        private static String pageKey(UUID runId, String cursor) {
            return runId + "|" + (cursor == null ? "" : cursor);
        }
    }
}
