package com.olivesmart.gateway;

import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.olivesmart.gateway.filter.RateLimitWebFilter;
import com.olivesmart.gateway.security.GatewayJwtValidators;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.client.MultipartBodyBuilder;
import org.springframework.security.oauth2.jwt.NimbusReactiveJwtDecoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.reactive.function.BodyInserters;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        classes = {ApiGatewayApplication.class, ApiGatewayIntegrationTest.TestJwtConfig.class}
)
class ApiGatewayIntegrationTest {

    static final String ISSUER = "http://localhost:8080";
    static final String AUDIENCE = "olivesmart-api";

    static KeyPair validKeyPair;
    static KeyPair wrongKeyPair;

    static HttpServer authStub;
    static HttpServer obsStub;
    static HttpServer analysisStub;
    static HttpServer alertStub;
    static int closedPort;

    @LocalServerPort
    int gatewayPort;

    @Autowired
    RateLimitWebFilter rateLimitWebFilter;

    WebTestClient webClient;

    @BeforeAll
    static void startStubs() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        validKeyPair = gen.generateKeyPair();
        wrongKeyPair = gen.generateKeyPair();

        // Auth Service stub
        authStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        authStub.createContext("/.well-known/openid-configuration", ex ->
                respondJson(ex, 200, "{\"issuer\":\"http://localhost:8080\",\"authorization_endpoint\":\"http://localhost:8080/oauth2/authorize\"}"));
        authStub.createContext("/oauth2/jwks", ex ->
                respondJson(ex, 200, "{\"keys\":[]}"));
        authStub.createContext("/api/v1/me", ex -> {
            String spoofed = ex.getRequestHeaders().getFirst("X-User-Id");
            String corr = ex.getRequestHeaders().getFirst("X-Correlation-Id");
            String auth = ex.getRequestHeaders().getFirst("Authorization");
            // Intentionally add a CORS header to verify Gateway deduplicates it
            ex.getResponseHeaders().add("Access-Control-Allow-Origin", "http://localhost:5173");
            respondJson(ex, 200, "{\"service\":\"auth\",\"spoofedHeader\":\"" + (spoofed == null ? "" : spoofed)
                    + "\",\"hasAuth\":" + (auth != null) + ",\"correlationId\":\"" + (corr == null ? "" : corr) + "\"}");
        });
        authStub.start();

        // Observation Service stub (includes multipart upload echo + query param echo + non-200 status pass-through)
        obsStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        obsStub.createContext("/api/v1/datasets", ex -> {
            String query = ex.getRequestURI().getRawQuery();
            respondJson(ex, 200, "{\"service\":\"observation\",\"query\":\"" + (query == null ? "" : query) + "\"}");
        });
        obsStub.createContext("/api/v1/imports", ex -> {
            byte[] body = ex.getRequestBody().readAllBytes();
            String ct = ex.getRequestHeaders().getFirst("Content-Type");
            respondJson(ex, 202, "{\"service\":\"observation\",\"bytes\":" + body.length
                    + ",\"multipart\":" + (ct != null && ct.startsWith("multipart/form-data")) + "}");
        });
        obsStub.start();

        // Analysis Service stub
        analysisStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        analysisStub.createContext("/api/v1/models", ex ->
                respondJson(ex, 200, "[{\"modelVersion\":\"V5\"}]"));
        analysisStub.createContext("/api/v1/analyses", ex ->
                respondJson(ex, 409, "{\"status\":409,\"message\":\"Conflict preserved\"}"));
        analysisStub.start();

        // Alert Service stub (includes streaming text/csv export)
        alertStub = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        alertStub.createContext("/api/v1/alerts/export", ex -> {
            byte[] csv = "id,area_id,week_start,status\na1,area-1,2024-04-15,OPEN\na2,area-1,2024-04-15,OPEN\n"
                    .getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().set("Content-Type", "text/csv;charset=UTF-8");
            ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"alerts.csv\"");
            ex.sendResponseHeaders(200, csv.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(csv);
            }
        });
        alertStub.createContext("/api/v1/alerts", ex ->
                respondJson(ex, 200, "{\"service\":\"alert\",\"items\":[]}"));
        alertStub.start();

        // Reserve and immediately close a port to simulate an unavailable service
        HttpServer tempClosed = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        closedPort = tempClosed.getAddress().getPort();
        tempClosed.stop(0);
    }

    @AfterAll
    static void stopStubs() {
        if (authStub != null) authStub.stop(0);
        if (obsStub != null) obsStub.stop(0);
        if (analysisStub != null) analysisStub.stop(0);
        if (alertStub != null) alertStub.stop(0);
    }

    @DynamicPropertySource
    static void gatewayProps(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.config.enabled", () -> "false");
        registry.add("eureka.client.enabled", () -> "false");
        registry.add("olivesmart.gateway.auth-issuer", () -> ISSUER);
        registry.add("olivesmart.gateway.user-audience", () -> AUDIENCE);
        registry.add("olivesmart.gateway.cors-allowed-origins", () -> "http://localhost:5173");
        registry.add("olivesmart.gateway.rate-limit.enabled", () -> "true");
        registry.add("olivesmart.gateway.rate-limit.requests-per-second", () -> "1");
        registry.add("olivesmart.gateway.rate-limit.burst-capacity", () -> "12");
        registry.add("olivesmart.gateway.metrics.username", () -> "prometheus");
        registry.add("olivesmart.gateway.metrics.password", () -> "test-metrics-secret");

        // Resolve lb://<service-id> via Spring Cloud SimpleDiscoveryClient in tests
        registry.add("spring.cloud.discovery.client.simple.instances.auth-service[0].uri",
                () -> "http://127.0.0.1:" + authStub.getAddress().getPort());
        registry.add("spring.cloud.discovery.client.simple.instances.observation-service[0].uri",
                () -> "http://127.0.0.1:" + obsStub.getAddress().getPort());
        registry.add("spring.cloud.discovery.client.simple.instances.analysis-service[0].uri",
                () -> "http://127.0.0.1:" + analysisStub.getAddress().getPort());
        registry.add("spring.cloud.discovery.client.simple.instances.alert-service[0].uri",
                () -> "http://127.0.0.1:" + alertStub.getAddress().getPort());
    }

    @BeforeEach
    void setupClient() {
        rateLimitWebFilter.reset();
        webClient = WebTestClient.bindToServer()
                .baseUrl("http://127.0.0.1:" + gatewayPort)
                .build();
    }

    @Test
    void routesToAllFourBusinessServicesPreservesQueryStatusAndStripsSpoofedHeaders() throws Exception {
        String token = signToken(validKeyPair, ISSUER, List.of(AUDIENCE), "user", Instant.now().plusSeconds(300), false);

        // 1. Auth service + spoofed header stripping + correlation ID propagation + CORS deduplication
        webClient.get().uri("/api/v1/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header("X-User-Id", "spoofed-admin-uuid")
                .header("X-Correlation-Id", "corr-test-001")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals("X-Correlation-Id", "corr-test-001")
                .expectHeader().value(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, v -> assertThat(v).isEqualTo("http://localhost:5173"))
                .expectBody()
                .jsonPath("$.service").isEqualTo("auth")
                .jsonPath("$.spoofedHeader").isEqualTo("")
                .jsonPath("$.hasAuth").isEqualTo(true)
                .jsonPath("$.correlationId").isEqualTo("corr-test-001");

        // 2. Observation service + query parameters preserved
        webClient.get().uri("/api/v1/datasets?areaId=00000000-0000-4000-8000-000000000001&page=0")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.service").isEqualTo("observation")
                .jsonPath("$.query").isEqualTo("areaId=00000000-0000-4000-8000-000000000001&page=0");

        // 3. Analysis service + 409 status code preserved without retry
        webClient.get().uri("/api/v1/models")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$[0].modelVersion").isEqualTo("V5");

        webClient.post().uri("/api/v1/analyses")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue("{}")
                .exchange()
                .expectStatus().isEqualTo(HttpStatus.CONFLICT);

        // 4. Alert service
        webClient.get().uri("/api/v1/alerts?areaId=00000000-0000-4000-8000-000000000001")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.service").isEqualTo("alert");
    }

    @Test
    void jwtValidationRejectsMissingInvalidExpiredWrongIssuerAudienceIdAndServiceTokens() throws Exception {
        // Missing token -> 401
        webClient.get().uri("/api/v1/me").exchange().expectStatus().isUnauthorized();

        // Malformed token -> 401
        webClient.get().uri("/api/v1/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer not.a.jwt")
                .exchange().expectStatus().isUnauthorized();

        // Wrong signature -> 401
        String wrongSig = signToken(wrongKeyPair, ISSUER, List.of(AUDIENCE), "user", Instant.now().plusSeconds(300), false);
        webClient.get().uri("/api/v1/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongSig)
                .exchange().expectStatus().isUnauthorized();

        // Expired token -> 401
        String expired = signToken(validKeyPair, ISSUER, List.of(AUDIENCE), "user", Instant.now().minusSeconds(120), false);
        webClient.get().uri("/api/v1/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + expired)
                .exchange().expectStatus().isUnauthorized();

        // Wrong issuer -> 401
        String wrongIss = signToken(validKeyPair, "http://evil.example", List.of(AUDIENCE), "user", Instant.now().plusSeconds(300), false);
        webClient.get().uri("/api/v1/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIss)
                .exchange().expectStatus().isUnauthorized();

        // Wrong audience -> 401
        String wrongAud = signToken(validKeyPair, ISSUER, List.of("other-api"), "user", Instant.now().plusSeconds(300), false);
        webClient.get().uri("/api/v1/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongAud)
                .exchange().expectStatus().isUnauthorized();

        // Technical service token -> 401
        String serviceToken = signToken(validKeyPair, ISSUER, List.of("olivesmart-internal"), "service", Instant.now().plusSeconds(300), false);
        webClient.get().uri("/api/v1/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceToken)
                .exchange().expectStatus().isUnauthorized();

        // OIDC ID token -> 401
        String idToken = signToken(validKeyPair, ISSUER, List.of("olivesmart-dev-public"), null, Instant.now().plusSeconds(300), true);
        webClient.get().uri("/api/v1/me")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + idToken)
                .exchange().expectStatus().isUnauthorized();

        // Public OIDC discovery & JWKS remain accessible without Bearer token
        webClient.get().uri("/.well-known/openid-configuration")
                .exchange()
                .expectStatus().isOk()
                .expectBody().jsonPath("$.issuer").isEqualTo(ISSUER);
        webClient.get().uri("/oauth2/jwks").exchange().expectStatus().isOk();
    }

    @Test
    void internalRoutesAndEncodedTraversalsAreBlockedEvenWithValidUserJwt() throws Exception {
        String token = signToken(validKeyPair, ISSUER, List.of(AUDIENCE), "user", Instant.now().plusSeconds(300), false);

        for (String forbiddenPath : List.of(
                "/internal/access",
                "/internal/datasets/1fbe60a3-1301-45be-8da6-b7ada8743f0b",
                "/internal/models",
                "/eureka/apps",
                "/config/auth-service/local",
                "/api/v1/%2e%2e/internal/access",
                "/api/v1/alerts;matrix=1/export",
                "/api/v1//alerts"
        )) {
            webClient.get().uri(java.net.URI.create("http://127.0.0.1:" + gatewayPort + forbiddenPath))
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .exchange()
                    .expectStatus().isForbidden();
        }
    }

    @Test
    void corsPreflightAllowsConfiguredOriginAndRejectsUnauthorizedOrigin() {
        webClient.options().uri("/api/v1/analyses")
                .header(HttpHeaders.ORIGIN, "http://localhost:5173")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS, "Authorization,Content-Type,Idempotency-Key")
                .exchange()
                .expectStatus().isOk()
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:5173")
                .expectHeader().valueEquals(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");

        webClient.options().uri("/api/v1/analyses")
                .header(HttpHeaders.ORIGIN, "https://untrusted.example")
                .header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "GET")
                .exchange()
                .expectStatus().isForbidden()
                .expectHeader().doesNotExist(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN);
    }

    @Test
    void forwardsMultipartUploadAndStreamingCsvExportIntact() throws Exception {
        String token = signToken(validKeyPair, ISSUER, List.of(AUDIENCE), "user", Instant.now().plusSeconds(300), false);

        // Multipart upload forwarding
        MultipartBodyBuilder multipart = new MultipartBodyBuilder();
        byte[] csvPayload = "pixel_id,year,week,ndvi\n1,2024,16,0.62\n".getBytes(StandardCharsets.UTF_8);
        multipart.part("file", new ByteArrayResource(csvPayload) {
            @Override
            public String getFilename() {
                return "sample.csv";
            }
        }).contentType(MediaType.parseMediaType("text/csv"));

        webClient.post().uri("/api/v1/imports")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(BodyInserters.fromMultipartData(multipart.build()))
                .exchange()
                .expectStatus().isAccepted()
                .expectBody()
                .jsonPath("$.service").isEqualTo("observation")
                .jsonPath("$.multipart").isEqualTo(true)
                .jsonPath("$.bytes").value((Integer b) -> assertThat(b).isGreaterThan(csvPayload.length));

        // Streaming CSV export forwarding
        webClient.get().uri("/api/v1/alerts/export?areaId=00000000-0000-4000-8000-000000000001")
                .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                .exchange()
                .expectStatus().isOk()
                .expectHeader().contentTypeCompatibleWith("text/csv")
                .expectHeader().value(HttpHeaders.CONTENT_DISPOSITION, v -> assertThat(v).contains("alerts.csv"))
                .expectBody(String.class)
                .value(body -> assertThat(body.lines().count()).isEqualTo(3));
    }

    @Test
    void rateLimitingReturns429AndActuatorMetricsRequiresAuth() throws Exception {
        // Minimal public health
        webClient.get().uri("/actuator/health")
                .exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP")
                .jsonPath("$.components").doesNotExist();

        // Protected Prometheus endpoint
        webClient.get().uri("/actuator/prometheus")
                .exchange()
                .expectStatus().isUnauthorized();

        String basic = "Basic " + Base64.getEncoder()
                .encodeToString("prometheus:test-metrics-secret".getBytes(StandardCharsets.UTF_8));
        webClient.get().uri("/actuator/prometheus")
                .header(HttpHeaders.AUTHORIZATION, basic)
                .exchange()
                .expectStatus().isOk()
                .expectBody(String.class)
                .value(body -> assertThat(body).contains("jvm_"));

        // Exceed burst capacity (12) -> 429 Too Many Requests
        rateLimitWebFilter.reset();
        String token = signToken(validKeyPair, ISSUER, List.of(AUDIENCE), "user", Instant.now().plusSeconds(300), false);
        int tooManyCount = 0;
        for (int i = 0; i < 20; i++) {
            var result = webClient.get().uri("/api/v1/models")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .exchange()
                    .returnResult(String.class);
            if (result.getStatus().equals(HttpStatus.TOO_MANY_REQUESTS)) {
                tooManyCount++;
                assertThat(result.getResponseHeaders().getFirst("Retry-After")).isEqualTo("1");
            }
        }
        assertThat(tooManyCount).isGreaterThan(0);
    }

    @Test
    void unavailableUpstreamReturnsSanitized503() throws Exception {
        // Stop alertStub momentarily to verify 503 behavior on real connection refusal, then restart it
        int alertPort = alertStub.getAddress().getPort();
        alertStub.stop(0);
        try {
            String token = signToken(validKeyPair, ISSUER, List.of(AUDIENCE), "user", Instant.now().plusSeconds(300), false);
            webClient.get().uri("/api/v1/alerts?areaId=00000000-0000-4000-8000-000000000001")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                    .exchange()
                    .expectStatus().isEqualTo(HttpStatus.SERVICE_UNAVAILABLE)
                    .expectBody()
                    .jsonPath("$.status").isEqualTo(503)
                    .jsonPath("$.message").isEqualTo("Requested backend service is currently unavailable");
        } finally {
            alertStub = HttpServer.create(new InetSocketAddress("127.0.0.1", alertPort), 0);
            alertStub.createContext("/api/v1/alerts", ex ->
                    respondJson(ex, 200, "{\"service\":\"alert\",\"items\":[]}"));
            alertStub.start();
        }
    }

    private static void respondJson(com.sun.net.httpserver.HttpExchange ex, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static String signToken(
            KeyPair kp, String issuer, List<String> audiences, String tokenKind, Instant exp, boolean includeNonce
    ) throws Exception {
        JWTClaimsSet.Builder b = new JWTClaimsSet.Builder()
                .subject(UUID.randomUUID().toString())
                .issuer(issuer)
                .audience(audiences)
                .issueTime(Date.from(Instant.now().minusSeconds(10)))
                .expirationTime(Date.from(exp));
        if (tokenKind != null) {
            b.claim("token_kind", tokenKind);
        }
        if (includeNonce) {
            b.claim("nonce", "oidc-nonce-123");
        }
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).type(JOSEObjectType.JWT).build(),
                b.build()
        );
        jwt.sign(new RSASSASigner((RSAPrivateKey) kp.getPrivate()));
        return jwt.serialize();
    }

    @TestConfiguration
    static class TestJwtConfig {
        @Bean
        @Primary
        ReactiveJwtDecoder testReactiveJwtDecoder() {
            NimbusReactiveJwtDecoder decoder = NimbusReactiveJwtDecoder
                    .withPublicKey((RSAPublicKey) validKeyPair.getPublic())
                    .build();
            decoder.setJwtValidator(GatewayJwtValidators.humanTokenValidator(ISSUER, AUDIENCE));
            return decoder;
        }
    }
}
