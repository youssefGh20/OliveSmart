package com.olivesmart.discovery;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "spring.cloud.config.enabled=false",
        "eureka.server.enable-self-preservation=false",
        "eureka.server.response-cache-update-interval-ms=100",
        "olivesmart.eureka.security.username=test-eureka",
        "olivesmart.eureka.security.password=test-eureka-secret"
})
class DiscoveryServerIntegrationTest {

    @LocalServerPort
    int port;

    private RestClient client() {
        return RestClient.builder()
                .baseUrl("http://127.0.0.1:" + port)
                .defaultStatusHandler(status -> true, (req, resp) -> {})
                .build();
    }

    private String basicAuth(String user, String pass) {
        return "Basic " + Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void healthIsMinimalAndPublicWhileRegistryRejectsUnauthenticatedAccess() {
        ResponseEntity<String> health = client().get()
                .uri("/actuator/health")
                .retrieve()
                .toEntity(String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("\"status\":\"UP\"").doesNotContain("components");

        ResponseEntity<String> unauthApps = client().get()
                .uri("/eureka/apps")
                .retrieve()
                .toEntity(String.class);
        assertThat(unauthApps.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<String> badAuth = client().get()
                .uri("/eureka/apps")
                .header(HttpHeaders.AUTHORIZATION, basicAuth("test-eureka", "wrong-secret"))
                .retrieve()
                .toEntity(String.class);
        assertThat(badAuth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        ResponseEntity<String> unauthDashboard = client().get()
                .uri("/")
                .retrieve()
                .toEntity(String.class);
        assertThat(unauthDashboard.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void supportsFullRegistrationLookupHeartbeatAndDeregistrationLifecycle() {
        String auth = basicAuth("test-eureka", "test-eureka-secret");
        String appName = "OBSERVATION-SERVICE";
        String instanceId = "127.0.0.1:observation-service:8082";

        String registrationJson = """
                {
                  "instance": {
                    "instanceId": "%s",
                    "hostName": "127.0.0.1",
                    "app": "%s",
                    "ipAddr": "127.0.0.1",
                    "status": "UP",
                    "port": {"$": 8082, "@enabled": "true"},
                    "healthCheckUrl": "http://127.0.0.1:8082/actuator/health",
                    "statusPageUrl": "http://127.0.0.1:8082/actuator/info",
                    "homePageUrl": "http://127.0.0.1:8082/",
                    "dataCenterInfo": {
                      "@class": "com.netflix.appinfo.InstanceInfo$DefaultDataCenterInfo",
                      "name": "MyOwn"
                    },
                    "leaseInfo": {
                      "renewalIntervalInSecs": 10,
                      "durationInSecs": 30
                    }
                  }
                }
                """.formatted(instanceId, appName);

        // 1. Register instance
        ResponseEntity<String> regResp = client().post()
                .uri("/eureka/apps/" + appName)
                .header(HttpHeaders.AUTHORIZATION, auth)
                .contentType(MediaType.APPLICATION_JSON)
                .body(registrationJson)
                .retrieve()
                .toEntity(String.class);
        assertThat(regResp.getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);

        // 2. Lookup registered service
        ResponseEntity<String> getResp = client().get()
                .uri("/eureka/apps/" + appName)
                .header(HttpHeaders.AUTHORIZATION, auth)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .toEntity(String.class);
        assertThat(getResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(getResp.getBody()).contains(instanceId).contains("\"status\":\"UP\"");

        // 3. Renew lease (heartbeat)
        ResponseEntity<String> hbResp = client().put()
                .uri("/eureka/apps/" + appName + "/" + instanceId + "?status=UP")
                .header(HttpHeaders.AUTHORIZATION, auth)
                .retrieve()
                .toEntity(String.class);
        assertThat(hbResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 4. Deregister instance
        ResponseEntity<String> delResp = client().delete()
                .uri("/eureka/apps/" + appName + "/" + instanceId)
                .header(HttpHeaders.AUTHORIZATION, auth)
                .retrieve()
                .toEntity(String.class);
        assertThat(delResp.getStatusCode()).isEqualTo(HttpStatus.OK);

        // 5. Confirm instance is removed from app registry
        ResponseEntity<String> afterDel = client().get()
                .uri("/eureka/apps/" + appName + "/" + instanceId)
                .header(HttpHeaders.AUTHORIZATION, auth)
                .accept(MediaType.APPLICATION_JSON)
                .retrieve()
                .toEntity(String.class);
        assertThat(afterDel.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
