package com.olivesmart.auth;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jose.util.JSONObjectUtils;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.olivesmart.auth.client.ObservationAreaClient;
import com.olivesmart.auth.config.AuthProperties;
import com.olivesmart.auth.entity.AuditEventEntity;
import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.RoleName;
import com.olivesmart.auth.entity.UserEntity;
import com.olivesmart.auth.exception.AuthApiException;
import com.olivesmart.auth.repository.AuditEventRepository;
import com.olivesmart.auth.repository.RoleRepository;
import com.olivesmart.auth.repository.StudyAreaGrantRepository;
import com.olivesmart.auth.repository.UserRepository;
import com.olivesmart.auth.service.AdminBootstrapRunner;
import com.olivesmart.auth.service.AuditService;
import com.olivesmart.auth.service.PasswordPolicyValidator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.util.UriComponentsBuilder;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(AuthServiceIntegrationTest.StubAreaClientConfig.class)
class AuthServiceIntegrationTest {

    private static final UUID MEKNES_AREA_ID = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID UNKNOWN_AREA_ID = UUID.fromString("99999999-9999-4999-8999-999999999999");
    private static final String DEV_CALLBACK = "http://127.0.0.1:8083/dev/callback";
    private static final String ADMIN_PASSWORD = "AdminSecretPassword#2026";
    private static final String USER_PASSWORD = "UserSecretPassword#2026";

    @Autowired private MockMvc mockMvc;
    @Autowired private JdbcTemplate jdbcTemplate;
    @Autowired private UserRepository userRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private StudyAreaGrantRepository grantRepository;
    @Autowired private AuditEventRepository auditEventRepository;
    @Autowired private PasswordEncoder passwordEncoder;
    @Autowired private RSAKey signingRsaKey;
    @Autowired private AuthProperties properties;
    @Autowired private PasswordPolicyValidator passwordPolicy;
    @Autowired private AuditService auditService;
    @Autowired private StubObservationAreaClient areaClient;

    private UserEntity adminUser;

    @BeforeEach
    void resetDatabase() {
        jdbcTemplate.execute(
                "TRUNCATE TABLE audit_events, study_area_grants, user_roles, users, "
                        + "oauth2_authorization, oauth2_authorization_consent CASCADE");
        areaClient.reset();
        adminUser = createSeededUser("admin@olivesmart.test", ADMIN_PASSWORD, true, RoleName.ADMIN);
    }

    // -------------------------------------------------------------------------
    // Database Integration & Discovery
    // -------------------------------------------------------------------------

    @Test
    void runsAgainstIsolatedAuthTestDbWithFlywayAndRegisteredClients() throws Exception {
        String dbName = jdbcTemplate.queryForObject("SELECT current_database()", String.class);
        assertThat(dbName).isEqualTo("auth_test_db");
        assertThat(dbName).isNotEqualTo("observation_db");

        Integer roleCount = jdbcTemplate.queryForObject("SELECT count(*) FROM roles", Integer.class);
        assertThat(roleCount).isEqualTo(3);

        Integer clientCount = jdbcTemplate.queryForObject("SELECT count(*) FROM oauth2_registered_client", Integer.class);
        assertThat(clientCount).isEqualTo(7);

        mockMvc.perform(get("/.well-known/openid-configuration"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.issuer").value(properties.issuer()))
                .andExpect(jsonPath("$.authorization_endpoint").value(properties.issuer() + "/oauth2/authorize"))
                .andExpect(jsonPath("$.token_endpoint").value(properties.issuer() + "/oauth2/token"))
                .andExpect(jsonPath("$.jwks_uri").value(properties.issuer() + "/oauth2/jwks"))
                .andExpect(jsonPath("$.revocation_endpoint").value(properties.issuer() + "/oauth2/revoke"));

        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"))
                .andExpect(jsonPath("$.components").doesNotExist());
    }

    // -------------------------------------------------------------------------
    // OAuth2 Authorization Code + PKCE, OIDC, JWT Validation & Refresh Rotation
    // -------------------------------------------------------------------------

    @Test
    void publicClientAuthorizationCodeWithPkceIssuesSignedJwtAndConsistentOidcSub() throws Exception {
        MockHttpSession session = formLogin("admin@olivesmart.test", ADMIN_PASSWORD);
        assertThat(auditEventRepository.findByEventTypeOrderByCreatedAtDesc("AUTH_LOGIN_SUCCESS")).isNotEmpty();

        Map<String, Object> tokenResponse = executeAuthorizationCodeFlow(
                session, "olivesmart-dev-public", null, DEV_CALLBACK, "openid profile email olivesmart.read");

        assertThat(tokenResponse).containsKey("access_token");
        assertThat(tokenResponse).containsKey("id_token");
        assertThat(tokenResponse).doesNotContainKey("refresh_token");

        String accessToken = (String) tokenResponse.get("access_token");
        String idToken = (String) tokenResponse.get("id_token");

        // Verify signature against live /oauth2/jwks
        String jwksJson = mockMvc.perform(get("/oauth2/jwks"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JWKSet jwkSet = JWKSet.parse(jwksJson);
        RSAKey publishedKey = (RSAKey) jwkSet.getKeys().getFirst();

        SignedJWT parsedAccess = SignedJWT.parse(accessToken);
        assertThat(parsedAccess.verify(new RSASSAVerifier(publishedKey))).isTrue();
        assertThat(parsedAccess.getJWTClaimsSet().getSubject()).isEqualTo(adminUser.getId().toString());
        assertThat(parsedAccess.getJWTClaimsSet().getIssuer()).isEqualTo(properties.issuer());
        assertThat(parsedAccess.getJWTClaimsSet().getAudience()).containsExactly(properties.userAudience());
        assertThat(parsedAccess.getJWTClaimsSet().getStringClaim("token_kind")).isEqualTo("user");
        assertThat(parsedAccess.getJWTClaimsSet().getStringListClaim("roles")).containsExactly("ADMIN");
        assertThat(parsedAccess.getJWTClaimsSet().getClaims()).doesNotContainKeys("passwordHash", "areaIds");

        SignedJWT parsedId = SignedJWT.parse(idToken);
        assertThat(parsedId.verify(new RSASSAVerifier(publishedKey))).isTrue();
        assertThat(parsedId.getJWTClaimsSet().getSubject()).isEqualTo(adminUser.getId().toString());
        assertThat(parsedId.getJWTClaimsSet().getStringClaim("email")).isEqualTo("admin@olivesmart.test");

        // Verify /userinfo returns the exact same stable user UUID sub claim
        mockMvc.perform(get("/userinfo")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sub").value(adminUser.getId().toString()))
                .andExpect(jsonPath("$.email").value("admin@olivesmart.test"));
    }

    @Test
    void rejectsMissingPkceWrongVerifierAndUnregisteredRedirectUri() throws Exception {
        MockHttpSession session = formLogin("admin@olivesmart.test", ADMIN_PASSWORD);

        // Missing code_challenge on public PKCE-required client
        mockMvc.perform(get("/oauth2/authorize")
                        .session(session)
                        .queryParam("response_type", "code")
                        .queryParam("client_id", "olivesmart-dev-public")
                        .queryParam("redirect_uri", DEV_CALLBACK)
                        .queryParam("scope", "openid"))
                .andExpect(status().is3xxRedirection())
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl()).contains("error=invalid_request"));

        // Unregistered redirect_uri must be rejected directly with 400 (never redirect to attacker)
        mockMvc.perform(get("/oauth2/authorize")
                        .session(session)
                        .queryParam("response_type", "code")
                        .queryParam("client_id", "olivesmart-dev-public")
                        .queryParam("redirect_uri", "https://attacker.example/callback")
                        .queryParam("scope", "openid")
                        .queryParam("code_challenge", s256Challenge("valid-verifier-012345678901234567890123456789"))
                        .queryParam("code_challenge_method", "S256"))
                .andExpect(status().isBadRequest());

        // Valid authorization code exchanged with WRONG code_verifier -> 400 invalid_grant
        String codeVerifier = "correct-pkce-verifier-012345678901234567890123456789";
        String code = authorizeForCode(session, "olivesmart-dev-public", DEV_CALLBACK,
                "openid", s256Challenge(codeVerifier));

        mockMvc.perform(post("/oauth2/token")
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "authorization_code")
                        .param("client_id", "olivesmart-dev-public")
                        .param("code", code)
                        .param("redirect_uri", DEV_CALLBACK)
                        .param("code_verifier", "wrong-pkce-verifier-012345678901234567890123456789"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_grant"));
    }

    @Test
    void confidentialBffClientSupportsRefreshRotationRejectsReusedTokenAndHonorsRevocation() throws Exception {
        MockHttpSession session = formLogin("admin@olivesmart.test", ADMIN_PASSWORD);
        String bffSecret = properties.clients().bff().clientSecret();

        Map<String, Object> initial = executeAuthorizationCodeFlow(
                session, "olivesmart-bff", bffSecret, DEV_CALLBACK, "openid profile olivesmart.read");
        String refresh1 = (String) initial.get("refresh_token");
        assertThat(refresh1).isNotBlank();

        // Authorization persisted in PostgreSQL
        Integer authRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM oauth2_authorization WHERE principal_name = ?",
                Integer.class, adminUser.getId().toString());
        assertThat(authRows).isGreaterThanOrEqualTo(1);

        // Rotate refresh token #1 -> receives refresh token #2
        String rotatedJson = mockMvc.perform(post("/oauth2/token")
                        .header(HttpHeaders.AUTHORIZATION, basicAuth("olivesmart-bff", bffSecret))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "refresh_token")
                        .param("refresh_token", refresh1))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.access_token").isNotEmpty())
                .andExpect(jsonPath("$.refresh_token").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        Map<String, Object> rotated = JSONObjectUtils.parse(rotatedJson);
        String refresh2 = (String) rotated.get("refresh_token");
        assertThat(refresh2).isNotEqualTo(refresh1);

        // Old refresh token #1 must now be rejected
        mockMvc.perform(post("/oauth2/token")
                        .header(HttpHeaders.AUTHORIZATION, basicAuth("olivesmart-bff", bffSecret))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "refresh_token")
                        .param("refresh_token", refresh1))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_grant"));

        // Explicit token revocation via POST /oauth2/revoke
        mockMvc.perform(post("/oauth2/revoke")
                        .header(HttpHeaders.AUTHORIZATION, basicAuth("olivesmart-bff", bffSecret))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("token", refresh2)
                        .param("token_type_hint", "refresh_token"))
                .andExpect(status().isOk());

        // Revoked refresh token #2 must be rejected
        mockMvc.perform(post("/oauth2/token")
                        .header(HttpHeaders.AUTHORIZATION, basicAuth("olivesmart-bff", bffSecret))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "refresh_token")
                        .param("refresh_token", refresh2))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_grant"));
    }

    @Test
    void rejectsExpiredInvalidIssuerInvalidAudienceAndUntrustedSignatureJwts() throws Exception {
        Instant now = Instant.now();

        // Expired token
        String expired = signCustomJwt(signingRsaKey, properties.issuer(), properties.userAudience(),
                adminUser.getId().toString(), "user", List.of("ADMIN"), now.minusSeconds(600), now.minusSeconds(60));
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + expired))
                .andExpect(status().isUnauthorized());

        // Wrong issuer
        String wrongIssuer = signCustomJwt(signingRsaKey, "https://evil-issuer.example", properties.userAudience(),
                adminUser.getId().toString(), "user", List.of("ADMIN"), now, now.plusSeconds(300));
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongIssuer))
                .andExpect(status().isUnauthorized());

        // Wrong audience
        String wrongAud = signCustomJwt(signingRsaKey, properties.issuer(), "some-other-api",
                adminUser.getId().toString(), "user", List.of("ADMIN"), now, now.plusSeconds(300));
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + wrongAud))
                .andExpect(status().isUnauthorized());

        // Untrusted RSA key signature
        RSAKey foreignKey = new RSAKeyGenerator(2048).keyID("foreign-kid").generate();
        String forged = signCustomJwt(foreignKey, properties.issuer(), properties.userAudience(),
                adminUser.getId().toString(), "user", List.of("ADMIN"), now, now.plusSeconds(300));
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + forged))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsInvalidLoginAndDisabledUserLoginAndRevokesRefreshOnDisable() throws Exception {
        // Invalid password records failure audit without exposing password
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("username", "admin@olivesmart.test")
                        .param("password", "WrongPassword123!"))
                .andExpect(status().is3xxRedirection())
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl()).contains("error"));

        List<AuditEventEntity> failures = auditEventRepository.findByEventTypeOrderByCreatedAtDesc("AUTH_LOGIN_FAILURE");
        assertThat(failures).isNotEmpty();
        assertThat(failures.getFirst().getDetails()).doesNotContain("WrongPassword123!");

        // Create enabled Agronome, obtain refresh token, then disable via Admin API
        UserEntity agronome = createSeededUser("agro@olivesmart.test", USER_PASSWORD, true, RoleName.AGRONOME);
        MockHttpSession agroSession = formLogin("agro@olivesmart.test", USER_PASSWORD);
        String bffSecret = properties.clients().bff().clientSecret();
        Map<String, Object> agroTokens = executeAuthorizationCodeFlow(
                agroSession, "olivesmart-bff", bffSecret, DEV_CALLBACK, "openid olivesmart.read");
        String agroRefresh = (String) agroTokens.get("refresh_token");

        String adminToken = obtainHumanAccessToken("admin@olivesmart.test", ADMIN_PASSWORD);
        mockMvc.perform(patch("/api/v1/users/{id}/status", agronome.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        // Disabled user cannot refresh previously issued token
        mockMvc.perform(post("/oauth2/token")
                        .header(HttpHeaders.AUTHORIZATION, basicAuth("olivesmart-bff", bffSecret))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "refresh_token")
                        .param("refresh_token", agroRefresh))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("invalid_grant"));

        // Disabled user cannot log in interactively
        mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("username", "agro@olivesmart.test")
                        .param("password", USER_PASSWORD))
                .andExpect(status().is3xxRedirection())
                .andExpect(result -> assertThat(result.getResponse().getRedirectedUrl()).contains("error"));
    }

    // -------------------------------------------------------------------------
    // User Management, RBAC, Last Active Admin Protection, Study-Area Grants & Internal Access
    // -------------------------------------------------------------------------

    @Test
    void adminUserManagementCrudPasswordHashingDuplicateEmailAndLastAdminProtection() throws Exception {
        String adminToken = obtainHumanAccessToken("admin@olivesmart.test", ADMIN_PASSWORD);

        // Create AGRONOME user
        String createdJson = mockMvc.perform(post("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Zaid",
                                  "lastName": "Missa",
                                  "email": "  Zaid.Missa@OliveSmart.MA ",
                                  "password": "AgronomeStrongPassword#2026",
                                  "roles": ["AGRONOME"]
                                }
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.email").value("zaid.missa@olivesmart.ma"))
                .andExpect(jsonPath("$.roles[0]").value("AGRONOME"))
                .andExpect(jsonPath("$.passwordHash").doesNotExist())
                .andExpect(jsonPath("$.password").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        UUID createdId = UUID.fromString((String) JSONObjectUtils.parse(createdJson).get("id"));

        // Password stored as BCrypt hash, never plaintext
        UserEntity persisted = userRepository.findById(createdId).orElseThrow();
        assertThat(persisted.getPasswordHash()).startsWith("$2a$").isNotEqualTo("AgronomeStrongPassword#2026");
        assertThat(passwordEncoder.matches("AgronomeStrongPassword#2026", persisted.getPasswordHash())).isTrue();

        // Duplicate email rejected with 409
        mockMvc.perform(post("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "firstName": "Duplicate",
                                  "lastName": "User",
                                  "email": "zaid.missa@olivesmart.ma",
                                  "password": "AnotherStrongPassword#2026",
                                  "roles": ["LECTEUR"]
                                }
                                """))
                .andExpect(status().isConflict());

        // Last active admin protection: cannot disable or remove ADMIN from sole active admin
        mockMvc.perform(patch("/api/v1/users/{id}/status", adminUser.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": false}"))
                .andExpect(status().isConflict());

        mockMvc.perform(put("/api/v1/users/{id}/roles", adminUser.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\": [\"LECTEUR\"]}"))
                .andExpect(status().isConflict());

        // Paginated listing works
        mockMvc.perform(get("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("page", "0")
                        .param("size", "10"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.items.length()").value(2));

        // Promote second user to ADMIN, then disabling the first admin succeeds
        mockMvc.perform(put("/api/v1/users/{id}/roles", createdId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\": [\"ADMIN\", \"AGRONOME\"]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.roles.length()").value(2));

        mockMvc.perform(patch("/api/v1/users/{id}/status", adminUser.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": false}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.enabled").value(false));

        assertThat(auditEventRepository.findByEventTypeOrderByCreatedAtDesc("USER_CREATED")).hasSize(1);
        assertThat(auditEventRepository.findByEventTypeOrderByCreatedAtDesc("USER_ROLES_UPDATED")).hasSize(1);
        assertThat(auditEventRepository.findByEventTypeOrderByCreatedAtDesc("USER_STATUS_UPDATED")).hasSize(1);
    }

    @Test
    void enforcesRoleBasedAuthorizationAndIsolatesMachineTokensFromHumanAdminApis() throws Exception {
        UserEntity lecteur = createSeededUser("lecteur@olivesmart.test", USER_PASSWORD, true, RoleName.LECTEUR);
        UserEntity agronome = createSeededUser("agronome@olivesmart.test", USER_PASSWORD, true, RoleName.AGRONOME);

        String lecteurToken = obtainHumanAccessToken("lecteur@olivesmart.test", USER_PASSWORD);
        String agronomeToken = obtainHumanAccessToken("agronome@olivesmart.test", USER_PASSWORD);
        String serviceAccessToken = obtainServiceAccessToken(
                "observation-service-client",
                properties.clients().observationService().clientSecret(),
                "access:read");

        // Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/me")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/users")).andExpect(status().isUnauthorized());
        mockMvc.perform(get("/internal/access")
                        .param("userId", lecteur.getId().toString())
                        .param("areaId", MEKNES_AREA_ID.toString()))
                .andExpect(status().isUnauthorized());

        // LECTEUR & AGRONOME can access /api/v1/me
        mockMvc.perform(get("/api/v1/me").header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(lecteur.getId().toString()))
                .andExpect(jsonPath("$.roles[0]").value("LECTEUR"));

        // LECTEUR & AGRONOME attempting ADMIN actions -> 403
        String createPayload = """
                {"firstName":"A","lastName":"B","email":"x@olivesmart.test","password":"LongPassword123!","roles":["LECTEUR"]}
                """;
        mockMvc.perform(post("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + lecteurToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(createPayload))
                .andExpect(status().isForbidden());

        mockMvc.perform(put("/api/v1/users/{id}/roles", agronome.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + agronomeToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"roles\": [\"ADMIN\"]}"))
                .andExpect(status().isForbidden());

        // Machine token must NOT be accepted on human ADMIN or /me endpoints
        mockMvc.perform(get("/api/v1/users")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceAccessToken))
                .andExpect(status().isUnauthorized());
        mockMvc.perform(get("/api/v1/me")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + serviceAccessToken))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void studyAreaGrantsVerifyObservationServiceAndInternalAccessEnforcesScopeGrantAndEnabledStatus() throws Exception {
        UserEntity agronome = createSeededUser("agro2@olivesmart.test", USER_PASSWORD, true, RoleName.AGRONOME);
        String adminToken = obtainHumanAccessToken("admin@olivesmart.test", ADMIN_PASSWORD);
        String accessReadToken = obtainServiceAccessToken(
                "observation-service-client",
                properties.clients().observationService().clientSecret(),
                "access:read");
        String areaReadOnlyToken = obtainServiceAccessToken(
                "auth-service-internal-client",
                properties.clients().authInternal().clientSecret(),
                "area:read");

        // Human admin token rejected on /internal/access
        mockMvc.perform(get("/internal/access")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .param("userId", agronome.getId().toString())
                        .param("areaId", MEKNES_AREA_ID.toString()))
                .andExpect(status().isUnauthorized());

        // Machine token lacking access:read scope -> 403 Forbidden
        mockMvc.perform(get("/internal/access")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + areaReadOnlyToken)
                        .param("userId", agronome.getId().toString())
                        .param("areaId", MEKNES_AREA_ID.toString()))
                .andExpect(status().isForbidden());

        // Unknown study area rejected (404), Observation Service down rejected (503) — never silently granted
        mockMvc.perform(put("/api/v1/users/{id}/areas/{areaId}", agronome.getId(), UNKNOWN_AREA_ID)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        assertThat(grantRepository.existsByUserIdAndAreaId(agronome.getId(), UNKNOWN_AREA_ID)).isFalse();

        areaClient.unavailable = true;
        mockMvc.perform(put("/api/v1/users/{id}/areas/{areaId}", agronome.getId(), MEKNES_AREA_ID)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isServiceUnavailable());
        assertThat(grantRepository.existsByUserIdAndAreaId(agronome.getId(), MEKNES_AREA_ID)).isFalse();
        areaClient.unavailable = false;

        // Without a grant, /internal/access denies access
        mockMvc.perform(get("/internal/access")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessReadToken)
                        .param("userId", agronome.getId().toString())
                        .param("areaId", MEKNES_AREA_ID.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.roles.length()").value(0));

        // Grant verified Meknes study area -> /internal/access allows with current DB roles
        mockMvc.perform(put("/api/v1/users/{id}/areas/{areaId}", agronome.getId(), MEKNES_AREA_ID)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userId").value(agronome.getId().toString()))
                .andExpect(jsonPath("$.areaId").value(MEKNES_AREA_ID.toString()));

        mockMvc.perform(get("/internal/access")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessReadToken)
                        .param("userId", agronome.getId().toString())
                        .param("areaId", MEKNES_AREA_ID.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(true))
                .andExpect(jsonPath("$.roles[0]").value("AGRONOME"));

        // Disabled user is immediately denied even while holding a grant
        mockMvc.perform(patch("/api/v1/users/{id}/status", agronome.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"enabled\": false}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/internal/access")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accessReadToken)
                        .param("userId", agronome.getId().toString())
                        .param("areaId", MEKNES_AREA_ID.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.allowed").value(false))
                .andExpect(jsonPath("$.roles.length()").value(0));

        // Revoke grant -> 204 No Content and audit event persisted
        mockMvc.perform(delete("/api/v1/users/{id}/areas/{areaId}", agronome.getId(), MEKNES_AREA_ID)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNoContent());

        assertThat(auditEventRepository.findByEventTypeOrderByCreatedAtDesc("STUDY_AREA_GRANTED")).hasSize(1);
        assertThat(auditEventRepository.findByEventTypeOrderByCreatedAtDesc("STUDY_AREA_REVOKED")).hasSize(1);

        // Technical clients for Analysis & ML Services issue dataset:read service tokens only
        for (String[] client : new String[][]{
                {"analysis-service-client", properties.clients().analysisService().clientSecret()},
                {"ml-service-client", properties.clients().mlService().clientSecret()}
        }) {
            String tok = obtainServiceAccessToken(client[0], client[1], "dataset:read");
            SignedJWT parsed = SignedJWT.parse(tok);
            assertThat(parsed.getJWTClaimsSet().getAudience()).containsExactly(properties.internalAudience());
            assertThat(parsed.getJWTClaimsSet().getStringClaim("token_kind")).isEqualTo("service");
            assertThat(parsed.getJWTClaimsSet().getClaims()).doesNotContainKey("roles");

            // ml-service-client cannot call /internal/access (missing access:read scope) -> 403
            if ("ml-service-client".equals(client[0])) {
                mockMvc.perform(get("/internal/access")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                                .param("userId", agronome.getId().toString())
                                .param("areaId", MEKNES_AREA_ID.toString()))
                        .andExpect(status().isForbidden());
            }
        }
    }

    @Test
    void adminBootstrapIsIdempotentAndDoesNotOverwriteExistingAdminPassword() throws Exception {
        jdbcTemplate.execute("TRUNCATE TABLE audit_events, study_area_grants, user_roles, users CASCADE");

        AuthProperties enabledProps = new AuthProperties(
                properties.issuer(), properties.userAudience(), properties.internalAudience(),
                properties.accessTokenTtl(), properties.refreshTokenTtl(), properties.serviceTokenTtl(),
                properties.keystore(),
                new AuthProperties.Bootstrap(true, "first-admin@olivesmart.test", "InitialBootstrap#2026"),
                properties.cors(), properties.clients(), properties.observationService()
        );
        AdminBootstrapRunner runner1 = new AdminBootstrapRunner(
                enabledProps, userRepository, roleRepository, passwordPolicy, passwordEncoder, auditService);
        runner1.run(new DefaultApplicationArguments());

        UserEntity created = userRepository.findByEmail("first-admin@olivesmart.test").orElseThrow();
        String originalHash = created.getPasswordHash();
        assertThat(passwordEncoder.matches("InitialBootstrap#2026", originalHash)).isTrue();

        // Re-running with a different password must NOT overwrite the existing admin password
        AuthProperties secondProps = new AuthProperties(
                properties.issuer(), properties.userAudience(), properties.internalAudience(),
                properties.accessTokenTtl(), properties.refreshTokenTtl(), properties.serviceTokenTtl(),
                properties.keystore(),
                new AuthProperties.Bootstrap(true, "first-admin@olivesmart.test", "AttemptedOverwrite#2026"),
                properties.cors(), properties.clients(), properties.observationService()
        );
        AdminBootstrapRunner runner2 = new AdminBootstrapRunner(
                secondProps, userRepository, roleRepository, passwordPolicy, passwordEncoder, auditService);
        runner2.run(new DefaultApplicationArguments());

        UserEntity reloaded = userRepository.findByEmail("first-admin@olivesmart.test").orElseThrow();
        assertThat(reloaded.getPasswordHash()).isEqualTo(originalHash);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private UserEntity createSeededUser(String email, String rawPassword, boolean enabled, RoleName... roleNames) {
        Set<RoleEntity> roles = Set.copyOf(roleRepository.findByNameIn(List.of(roleNames)));
        UserEntity user = new UserEntity(
                UUID.randomUUID(), "Olive", "User", email, passwordEncoder.encode(rawPassword), enabled);
        user.setRoles(roles);
        return userRepository.save(user);
    }

    private MockHttpSession formLogin(String email, String password) throws Exception {
        MvcResult result = mockMvc.perform(post("/login")
                        .with(csrf())
                        .param("username", email)
                        .param("password", password))
                .andExpect(status().is3xxRedirection())
                .andExpect(r -> assertThat(r.getResponse().getRedirectedUrl()).doesNotContain("error"))
                .andReturn();
        return (MockHttpSession) result.getRequest().getSession(false);
    }

    private String authorizeForCode(
            MockHttpSession session, String clientId, String redirectUri, String scope, String codeChallenge
    ) throws Exception {
        MvcResult result = mockMvc.perform(get("/oauth2/authorize")
                        .session(session)
                        .queryParam("response_type", "code")
                        .queryParam("client_id", clientId)
                        .queryParam("redirect_uri", redirectUri)
                        .queryParam("scope", scope)
                        .queryParam("state", "test-state-123")
                        .queryParam("code_challenge", codeChallenge)
                        .queryParam("code_challenge_method", "S256"))
                .andExpect(status().is3xxRedirection())
                .andReturn();

        String redirectedUrl = result.getResponse().getRedirectedUrl();
        assertThat(redirectedUrl).startsWith(redirectUri);
        String code = UriComponentsBuilder.fromUriString(redirectedUrl).build().getQueryParams().getFirst("code");
        assertThat(code).isNotBlank();
        return code;
    }

    private Map<String, Object> executeAuthorizationCodeFlow(
            MockHttpSession session, String clientId, String clientSecret, String redirectUri, String scope
    ) throws Exception {
        String verifier = "pkce-verifier-" + UUID.randomUUID() + "-" + UUID.randomUUID();
        String code = authorizeForCode(session, clientId, redirectUri, scope, s256Challenge(verifier));

        var tokenReq = post("/oauth2/token")
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .param("grant_type", "authorization_code")
                .param("code", code)
                .param("redirect_uri", redirectUri)
                .param("code_verifier", verifier);

        if (clientSecret != null) {
            tokenReq.header(HttpHeaders.AUTHORIZATION, basicAuth(clientId, clientSecret));
        } else {
            tokenReq.param("client_id", clientId);
        }

        String json = mockMvc.perform(tokenReq)
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return JSONObjectUtils.parse(json);
    }

    private String obtainHumanAccessToken(String email, String password) throws Exception {
        MockHttpSession session = formLogin(email, password);
        Map<String, Object> tokens = executeAuthorizationCodeFlow(
                session, "olivesmart-dev-public", null, DEV_CALLBACK, "openid profile email olivesmart.read");
        return (String) tokens.get("access_token");
    }

    private String obtainServiceAccessToken(String clientId, String clientSecret, String scope) throws Exception {
        String json = mockMvc.perform(post("/oauth2/token")
                        .header(HttpHeaders.AUTHORIZATION, basicAuth(clientId, clientSecret))
                        .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                        .param("grant_type", "client_credentials")
                        .param("scope", scope))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return (String) JSONObjectUtils.parse(json).get("access_token");
    }

    private static String s256Challenge(String verifier) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static String basicAuth(String clientId, String secret) {
        return "Basic " + Base64.getEncoder().encodeToString(
                (clientId + ":" + secret).getBytes(StandardCharsets.UTF_8));
    }

    private static String signCustomJwt(
            RSAKey key, String issuer, String audience, String subject,
            String tokenKind, List<String> roles, Instant iat, Instant exp
    ) throws Exception {
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .issuer(issuer)
                .audience(audience)
                .subject(subject)
                .issueTime(Date.from(iat))
                .expirationTime(Date.from(exp))
                .claim("token_kind", tokenKind)
                .claim("roles", roles)
                .build();
        SignedJWT jwt = new SignedJWT(
                new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
        jwt.sign(new RSASSASigner(key));
        return jwt.serialize();
    }

    @TestConfiguration
    static class StubAreaClientConfig {
        @Bean
        @Primary
        StubObservationAreaClient stubObservationAreaClient() {
            return new StubObservationAreaClient();
        }
    }

    static final class StubObservationAreaClient implements ObservationAreaClient {
        boolean unavailable = false;

        void reset() {
            unavailable = false;
        }

        @Override
        public void assertAreaExists(UUID areaId) {
            if (unavailable) {
                throw new AuthApiException(HttpStatus.SERVICE_UNAVAILABLE, "Observation Service unavailable");
            }
            if (!MEKNES_AREA_ID.equals(areaId)) {
                throw new AuthApiException(HttpStatus.NOT_FOUND, "Study area not found");
            }
        }
    }
}
