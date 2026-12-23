package com.olivesmart.configserver;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class ConfigServerIntegrationTest {

    @TempDir
    static Path tempGitRepo;

    static String expectedCommitSha;

    @Autowired
    MockMvc mockMvc;

    @BeforeAll
    static void initTempGitRepo() throws Exception {
        Path sourceConfigRepo = Path.of("../../config-repo").toAbsolutePath().normalize();
        try (Stream<Path> files = Files.list(sourceConfigRepo)) {
            for (Path file : files.filter(p -> p.toString().endsWith(".yml")).toList()) {
                Files.copy(file, tempGitRepo.resolve(file.getFileName()));
            }
        }
        runGit("init", "-b", "main");
        runGit("config", "user.name", "OliveSmart Test");
        runGit("config", "user.email", "test@olivesmart.local");
        runGit("add", "-A");
        runGit("commit", "-m", "Initial test config commit");
        expectedCommitSha = runGit("rev-parse", "HEAD").trim();
    }

    @DynamicPropertySource
    static void configProps(DynamicPropertyRegistry registry) {
        registry.add("spring.cloud.config.server.git.uri", () -> tempGitRepo.toUri().toString());
        registry.add("spring.cloud.config.server.git.default-label", () -> "main");
        registry.add("olivesmart.config.security.admin-username", () -> "config-admin");
        registry.add("olivesmart.config.security.admin-password", () -> "test-admin-secret");
        registry.add("olivesmart.config.security.clients.alert-service", () -> "test-alert-secret");
        registry.add("olivesmart.config.security.clients.auth-service", () -> "test-auth-secret");
        registry.add("olivesmart.config.security.clients.observation-service", () -> "test-obs-secret");
    }

    @Test
    void healthIsPublicAndMinimalWhileConfigRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());

        // Missing auth -> 401
        mockMvc.perform(get("/alert-service/local"))
                .andExpect(status().isUnauthorized());

        // Wrong password -> 401
        mockMvc.perform(get("/alert-service/local")
                        .with(httpBasic("alert-service", "wrong-password")))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void serviceClientCanFetchOnlyOwnConfigAndGetsGitVersionWithZeroSecrets() throws Exception {
        MvcResult res = mockMvc.perform(get("/alert-service/local/main")
                        .with(httpBasic("alert-service", "test-alert-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("alert-service"))
                .andExpect(jsonPath("$.version").value(expectedCommitSha))
                .andReturn();

        String body = res.getResponse().getContentAsString();
        assertThat(body).contains("\"server.port\":8086");
        assertThat(body).contains("\"olivesmart.alert.priority-page-size\":500");
        assertThat(body).contains("\"eureka.client.enabled\":true");
        // Verify zero secret credentials are committed or returned by Config Server
        assertThat(body).doesNotContain("test-admin-secret");
        assertThat(body).doesNotContain("test-alert-secret");
        assertThat(body).doesNotContain("BEGIN PRIVATE KEY");

        // Cross-service request is strictly forbidden (403)
        mockMvc.perform(get("/auth-service/local")
                        .with(httpBasic("alert-service", "test-alert-secret")))
                .andExpect(status().isForbidden());

        // Unknown / non-existent application is forbidden for service client
        mockMvc.perform(get("/unknown-service/local")
                        .with(httpBasic("alert-service", "test-alert-secret")))
                .andExpect(status().isForbidden());
    }

    @Test
    void adminResolvesDockerProfileAndInvalidLabelFailsSafely() throws Exception {
        MvcResult dockerRes = mockMvc.perform(get("/observation-service/docker/main")
                        .with(httpBasic("config-admin", "test-admin-secret")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(expectedCommitSha))
                .andReturn();

        String body = dockerRes.getResponse().getContentAsString();
        assertThat(body).contains("jdbc:postgresql://postgres:5432/observation_db");
        assertThat(body).contains("http://auth-service:8083/oauth2/jwks");

        // Non-existent Git label fails cleanly with 404 (triggers client fail-fast)
        mockMvc.perform(get("/observation-service/docker/non-existent-branch")
                        .with(httpBasic("config-admin", "test-admin-secret")))
                .andExpect(status().isNotFound());
    }

    private static String runGit(String... args) throws Exception {
        List<String> cmd = new java.util.ArrayList<>();
        cmd.add("git");
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd)
                .directory(tempGitRepo.toFile())
                .redirectErrorStream(true)
                .start();
        String output = new String(p.getInputStream().readAllBytes());
        int code = p.waitFor();
        if (code != 0) {
            throw new IllegalStateException("git " + String.join(" ", args) + " failed: " + output);
        }
        return output;
    }
}
