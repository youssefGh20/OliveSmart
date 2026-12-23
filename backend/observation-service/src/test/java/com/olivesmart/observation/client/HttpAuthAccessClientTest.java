package com.olivesmart.observation.client;

import com.olivesmart.observation.config.ObservationAuthProperties;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class HttpAuthAccessClientTest {

    private static final UUID USER_ID = UUID.fromString("10000000-0000-4000-8000-000000000010");
    private static final UUID AREA_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");

    private HttpServer server;
    private String baseUrl;

    private final AtomicInteger tokenCalls = new AtomicInteger();
    private final AtomicInteger accessCalls = new AtomicInteger();
    private final AtomicReference<Integer> tokenStatus = new AtomicReference<>(200);
    private final AtomicReference<String> tokenBody = new AtomicReference<>(
            "{\"access_token\":\"svc-token-1\",\"expires_in\":300}");
    private final AtomicReference<Integer> accessStatus = new AtomicReference<>(200);
    private final AtomicReference<String> accessBody = new AtomicReference<>(
            "{\"allowed\":true,\"roles\":[\"AGRONOME\",null,\"LECTEUR\"]}");

    @BeforeEach
    void startServer() throws IOException {
        tokenCalls.set(0);
        accessCalls.set(0);
        tokenStatus.set(200);
        tokenBody.set("{\"access_token\":\"svc-token-1\",\"expires_in\":300}");
        accessStatus.set(200);
        accessBody.set("{\"allowed\":true,\"roles\":[\"AGRONOME\",null,\"LECTEUR\"]}");

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/oauth2/token", exchange -> {
            tokenCalls.incrementAndGet();
            writeJson(exchange, tokenStatus.get(), tokenBody.get());
        });
        server.createContext("/internal/access", exchange -> {
            accessCalls.incrementAndGet();
            writeJson(exchange, accessStatus.get(), accessBody.get());
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    private ObservationAuthProperties props(String url, String clientId, String clientSecret) {
        return new ObservationAuthProperties(
                url,
                url,
                url + "/oauth2/jwks",
                "olivesmart-api",
                "olivesmart-internal",
                clientId,
                clientSecret,
                Duration.ofSeconds(2),
                Duration.ofSeconds(2),
                List.of()
        );
    }

    private static void writeJson(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
        if (body != null && !body.isEmpty()) {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
        }
        exchange.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
        exchange.close();
    }

    @Test
    void acquiresTokenOnceCachesItAndParsesAllowedRoles() {
        HttpAuthAccessClient client = new HttpAuthAccessClient(props(baseUrl, "obs-client", "obs-secret"));

        AuthAccessClient.AccessDecision first = client.checkAccess(USER_ID, AREA_ID);
        AuthAccessClient.AccessDecision second = client.checkAccess(USER_ID, AREA_ID);

        assertThat(first.allowed()).isTrue();
        assertThat(first.roles()).containsExactlyInAnyOrder("AGRONOME", "LECTEUR");
        assertThat(second.allowed()).isTrue();
        assertThat(tokenCalls.get()).isEqualTo(1);
        assertThat(accessCalls.get()).isEqualTo(2);
    }

    @Test
    void returnsDeniedDecisionWhenAuthReturnsAllowedFalseWithoutRoles() {
        accessBody.set("{\"allowed\":false}");
        HttpAuthAccessClient client = new HttpAuthAccessClient(props(baseUrl, "obs-client", "obs-secret"));

        AuthAccessClient.AccessDecision decision = client.checkAccess(USER_ID, AREA_ID);

        assertThat(decision.allowed()).isFalse();
        assertThat(decision.roles()).isEmpty();
    }

    @Test
    void refreshesTokenWhenShortExpiryFallsWithinSkewAndHandlesMissingExpiresIn() {
        tokenBody.set("{\"access_token\":\"short-lived\",\"expires_in\":1}");
        HttpAuthAccessClient client = new HttpAuthAccessClient(props(baseUrl, "obs-client", "obs-secret"));

        client.checkAccess(USER_ID, AREA_ID);
        tokenBody.set("{\"access_token\":\"default-ttl\"}");
        client.checkAccess(USER_ID, AREA_ID);
        client.checkAccess(USER_ID, AREA_ID);

        assertThat(tokenCalls.get()).isEqualTo(2);
        assertThat(accessCalls.get()).isEqualTo(3);
    }

    @Test
    void evictsCachedTokenOn401AndFailsClosedWith503() {
        HttpAuthAccessClient client = new HttpAuthAccessClient(props(baseUrl, "obs-client", "obs-secret"));
        assertThat(client.checkAccess(USER_ID, AREA_ID).allowed()).isTrue();
        assertThat(tokenCalls.get()).isEqualTo(1);

        accessStatus.set(401);
        accessBody.set("{\"error\":\"unauthorized\"}");
        assertThatThrownBy(() -> client.checkAccess(USER_ID, AREA_ID))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        // Next call must re-acquire token because 401 evicted the cached token.
        accessStatus.set(200);
        accessBody.set("{\"allowed\":true,\"roles\":[\"LECTEUR\"]}");
        assertThat(client.checkAccess(USER_ID, AREA_ID).allowed()).isTrue();
        assertThat(tokenCalls.get()).isEqualTo(2);
    }

    @Test
    void failsClosedWith503On403EmptyBody500OrBadTokenResponse() {
        HttpAuthAccessClient client = new HttpAuthAccessClient(props(baseUrl, "obs-client", "obs-secret"));

        accessStatus.set(403);
        accessBody.set("{\"error\":\"forbidden\"}");
        assertThatThrownBy(() -> client.checkAccess(USER_ID, AREA_ID))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        accessStatus.set(200);
        accessBody.set("");
        assertThatThrownBy(() -> client.checkAccess(USER_ID, AREA_ID))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        accessStatus.set(500);
        accessBody.set("{\"error\":\"boom\"}");
        assertThatThrownBy(() -> client.checkAccess(USER_ID, AREA_ID))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));

        // Missing access_token from token endpoint
        tokenBody.set("{\"token_type\":\"Bearer\"}");
        HttpAuthAccessClient freshClient = new HttpAuthAccessClient(props(baseUrl, "obs-client", "obs-secret"));
        assertThatThrownBy(() -> freshClient.checkAccess(USER_ID, AREA_ID))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }

    @Test
    void failsClosedWhenClientCredentialsMissingAndSupportsDefaultPropertyFallbacks() {
        HttpAuthAccessClient missingCreds = new HttpAuthAccessClient(
                new ObservationAuthProperties(null, null, null, null, null, " ", "", null, null, null));

        assertThatThrownBy(() -> missingCreds.checkAccess(USER_ID, AREA_ID))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode())
                        .isEqualTo(HttpStatus.SERVICE_UNAVAILABLE));
    }
}
