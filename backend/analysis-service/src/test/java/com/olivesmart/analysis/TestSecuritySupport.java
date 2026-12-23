package com.olivesmart.analysis;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.olivesmart.analysis.client.AuthAccessClient;
import com.olivesmart.analysis.client.MlModelRegistryClient;
import com.olivesmart.analysis.client.ObservationDatasetClient;
import com.olivesmart.analysis.config.AnalysisProperties;
import com.olivesmart.analysis.security.AnalysisJwtValidators;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Isolated test-only security and downstream registry fakes.
 * Never packaged into production artifacts.
 */
@TestConfiguration
public class TestSecuritySupport {

    public static final String TEST_ISSUER = "http://test-auth.olivesmart.local";
    public static final String V5_MANIFEST_CHECKSUM =
            "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90";
    public static final String SATELLITE_ONLY_CHECKSUM =
            "1111111111111111111111111111111111111111111111111111111111111111";

    public static final List<String> V5_DETECTORS = List.of(
            "seasonal_zscore",
            "isolation_forest",
            "one_class_svm",
            "dense_autoencoder",
            "lstm_autoencoder",
            "xgboost_no_weather",
            "xgboost_with_weather"
    );

    public static final List<String> V5_PREDICTORS = List.of(
            "seasonal_median",
            "persistence",
            "xgboost_no_weather",
            "xgboost_with_weather"
    );

    @Bean
    public TestJwtFactory testJwtFactory() throws JOSEException {
        return new TestJwtFactory();
    }

    @Bean("humanJwtDecoder")
    @Primary
    public JwtDecoder testHumanJwtDecoder(TestJwtFactory factory, AnalysisProperties properties) throws JOSEException {
        return AnalysisJwtValidators.humanJwtDecoderForPublicKey(
                factory.rsaKey().toRSAPublicKey(), properties.authIssuer(), properties.userAudience());
    }

    @Bean("internalJwtDecoder")
    public JwtDecoder testInternalJwtDecoder(TestJwtFactory factory, AnalysisProperties properties) throws JOSEException {
        return AnalysisJwtValidators.internalJwtDecoderForPublicKey(
                factory.rsaKey().toRSAPublicKey(), properties.authIssuer(), properties.internalAudience());
    }

    @Bean
    @Primary
    public StubAuthAccessClient stubAuthAccessClient() {
        return new StubAuthAccessClient();
    }

    @Bean
    @Primary
    public StubObservationDatasetClient stubObservationDatasetClient() {
        return new StubObservationDatasetClient();
    }

    @Bean
    @Primary
    public StubMlModelRegistryClient stubMlModelRegistryClient() {
        return new StubMlModelRegistryClient();
    }

    public static class TestJwtFactory {
        private final RSAKey rsaKey;
        private final RSASSASigner signer;

        public TestJwtFactory() throws JOSEException {
            this.rsaKey = new RSAKeyGenerator(2048).keyID("test-kid").generate();
            this.signer = new RSASSASigner(this.rsaKey);
        }

        public RSAKey rsaKey() {
            return rsaKey;
        }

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

        public String expiredUserToken(UUID userId, List<String> roles) {
            return sign(new JWTClaimsSet.Builder()
                    .issuer(TEST_ISSUER)
                    .subject(userId.toString())
                    .audience("olivesmart-api")
                    .claim("token_kind", "user")
                    .claim("roles", roles)
                    .issueTime(Date.from(Instant.now().minusSeconds(600)))
                    .expirationTime(Date.from(Instant.now().minusSeconds(120)))
                    .build());
        }

        public String wrongAudienceUserToken(UUID userId, List<String> roles) {
            return sign(new JWTClaimsSet.Builder()
                    .issuer(TEST_ISSUER)
                    .subject(userId.toString())
                    .audience("some-other-service")
                    .claim("token_kind", "user")
                    .claim("roles", roles)
                    .issueTime(Date.from(Instant.now()))
                    .expirationTime(Date.from(Instant.now().plusSeconds(600)))
                    .build());
        }

        public String idToken(UUID userId, List<String> roles) {
            return sign(new JWTClaimsSet.Builder()
                    .issuer(TEST_ISSUER)
                    .subject(userId.toString())
                    .audience("olivesmart-dev-public")
                    .claim("nonce", "abc123")
                    .claim("roles", roles)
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
            grants.put(key(userId, areaId), new AccessDecision(true, roles));
        }

        public void deny(UUID userId, UUID areaId) {
            grants.put(key(userId, areaId), new AccessDecision(false, Set.of()));
        }

        public void setUnavailable(boolean unavailable) {
            this.unavailable = unavailable;
        }

        @Override
        public AccessDecision checkAccess(UUID userId, UUID areaId) {
            if (unavailable) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Authorization service unavailable");
            }
            return grants.getOrDefault(key(userId, areaId), new AccessDecision(false, Set.of()));
        }

        private static String key(UUID userId, UUID areaId) {
            return userId + "|" + areaId;
        }
    }

    public static class StubObservationDatasetClient implements ObservationDatasetClient {
        private final Map<UUID, DatasetMetadata> datasets = new ConcurrentHashMap<>();

        public void reset() {
            datasets.clear();
        }

        public void register(DatasetMetadata metadata) {
            datasets.put(metadata.datasetVersion(), metadata);
        }

        @Override
        public DatasetMetadata getDataset(UUID datasetId) {
            DatasetMetadata found = datasets.get(datasetId);
            if (found == null) {
                throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Dataset version not found");
            }
            return found;
        }
    }

    public static class StubMlModelRegistryClient implements MlModelRegistryClient {
        private volatile boolean unavailable = false;
        private volatile List<ModelManifest> manifests = defaultManifests();

        public void reset() {
            this.unavailable = false;
            this.manifests = defaultManifests();
        }

        public void setUnavailable(boolean unavailable) {
            this.unavailable = unavailable;
        }

        public static List<ModelManifest> defaultManifests() {
            return List.of(
                    new ModelManifest(
                            "V5",
                            V5_MANIFEST_CHECKSUM,
                            "OliveSmart V5 multi-detector ensemble (7 detectors + 4 NDVI predictors)",
                            true,
                            2,
                            V5_DETECTORS,
                            V5_PREDICTORS,
                            "{\"modelVersion\":\"V5\",\"requiresWeather\":true,\"minHistoryYears\":2}"
                    ),
                    new ModelManifest(
                            "V5_NO_WEATHER",
                            SATELLITE_ONLY_CHECKSUM,
                            "Satellite-only variant",
                            false,
                            2,
                            List.of("seasonal_zscore", "isolation_forest"),
                            List.of("seasonal_median", "persistence"),
                            "{\"modelVersion\":\"V5_NO_WEATHER\",\"requiresWeather\":false,\"minHistoryYears\":2}"
                    )
            );
        }

        @Override
        public List<ModelManifest> listModels() {
            if (unavailable) {
                throw new ResponseStatusException(
                        HttpStatus.SERVICE_UNAVAILABLE, "ML model registry service is currently unavailable");
            }
            return manifests;
        }
    }
}
