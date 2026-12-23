package com.olivesmart.observation.security;

import com.olivesmart.observation.client.AuthAccessClient;
import com.olivesmart.observation.exception.ObservationExceptionHandler;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ObservationSecurityUnitTest {

    private static final UUID USER_ID = UUID.fromString("40000000-0000-4000-8000-000000000001");
    private static final UUID AREA_1 = UUID.fromString("00000000-0000-4000-8000-000000000001");
    private static final UUID AREA_2 = UUID.fromString("00000000-0000-4000-8000-000000000002");

    @Test
    void jwtConverterHandlesRoleNormalizationCollectionScopesScpAndServiceIsolation() {
        OliveJwtAuthenticationConverter converter = new OliveJwtAuthenticationConverter();

        // User token with ROLE_ prefix, blank/null/unknown roles, and collection scope claim
        Jwt userJwt = new Jwt("tok1", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "RS256"),
                Map.of(
                        "sub", USER_ID.toString(),
                        "token_kind", "user",
                        "roles", Arrays.asList("ROLE_agronome", " ", null, "UNKNOWN_ROLE", "ADMIN"),
                        "scope", List.of("olivesmart.read", "olivesmart.write")
                ));
        var userAuth = converter.convert(userJwt);
        assertThat(userAuth.getAuthorities().stream().map(GrantedAuthority::getAuthority))
                .containsExactlyInAnyOrder(
                        "SCOPE_olivesmart.read",
                        "SCOPE_olivesmart.write",
                        "TOKEN_KIND_USER",
                        "ROLE_AGRONOME",
                        "ROLE_ADMIN");

        // Service token with scp claim ignores any human roles
        Jwt serviceJwt = new Jwt("tok2", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "RS256"),
                Map.of(
                        "sub", "analysis-service-client",
                        "token_kind", "service",
                        "roles", List.of("ADMIN"),
                        "scp", List.of("dataset:read")
                ));
        var serviceAuth = converter.convert(serviceJwt);
        assertThat(serviceAuth.getAuthorities().stream().map(GrantedAuthority::getAuthority))
                .containsExactlyInAnyOrder("SCOPE_dataset:read", "TOKEN_KIND_SERVICE");

        // Unknown token_kind without scope claims gets no role/kind authorities
        Jwt unknownJwt = new Jwt("tok3", Instant.now(), Instant.now().plusSeconds(60),
                Map.of("alg", "RS256"),
                Map.of("sub", "other", "token_kind", "other"));
        assertThat(converter.convert(unknownJwt).getAuthorities()).isEmpty();
    }

    @Test
    void areaAccessServiceValidatesAuthenticationIdentityAndRoles() {
        AreaAccessService service = new AreaAccessService((userId, areaId) -> {
            if (AREA_1.equals(areaId)) {
                return new AuthAccessClient.AccessDecision(true, Set.of("AGRONOME"));
            }
            return new AuthAccessClient.AccessDecision(true, Set.of("LECTEUR"));
        });

        // Null / unauthenticated / non-UUID principal -> 401
        assertThatThrownBy(() -> service.extractUserId(null))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));

        var unauth = new TestingAuthenticationToken(USER_ID.toString(), "cred");
        unauth.setAuthenticated(false);
        assertThatThrownBy(() -> service.extractUserId(unauth))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));

        var nonUuid = new TestingAuthenticationToken("not-a-uuid", "cred", "ROLE_LECTEUR");
        assertThatThrownBy(() -> service.extractUserId(nonUuid))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED));

        var validAuth = new TestingAuthenticationToken(USER_ID.toString(), "cred", "ROLE_AGRONOME");
        service.requireAreaImport(validAuth, AREA_1);
        service.requireAreaRead(validAuth, AREA_2);
        assertThat(service.filterAuthorizedAreasForRead(validAuth, List.of(AREA_1, AREA_2)))
                .containsExactlyInAnyOrder(AREA_1, AREA_2);

        // LECTEUR cannot import into AREA_2 -> 403
        assertThatThrownBy(() -> service.requireAreaImport(validAuth, AREA_2))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));

        // Granted but with unrecognized role -> 403
        AreaAccessService unknownRoleService = new AreaAccessService(
                (u, a) -> new AuthAccessClient.AccessDecision(true, Set.of("OTHER")));
        assertThatThrownBy(() -> unknownRoleService.requireAreaRead(validAuth, AREA_1))
                .isInstanceOf(ResponseStatusException.class)
                .satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
    }

    @Test
    void exceptionHandlerSanitizesAllErrorResponses() {
        ObservationExceptionHandler handler = new ObservationExceptionHandler();
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/api/v1/datasets");

        var rse = handler.handleResponseStatus(new ResponseStatusException(HttpStatus.CONFLICT), req);
        assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(rse.getBody()).containsEntry("message", "Conflict");

        var badReq = handler.handleBadRequest(new IllegalArgumentException("bad"), req);
        assertThat(badReq.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        var tooLarge = handler.handlePayloadTooLarge(new MaxUploadSizeExceededException(100), req);
        assertThat(tooLarge.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);

        var unauth = handler.handleAuth(new BadCredentialsException("bad"), req);
        assertThat(unauth.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        var denied = handler.handleAccessDenied(new AccessDeniedException("no"), req);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        var unexpected = handler.handleUnexpected(new RuntimeException("internal sql detail"), req);
        assertThat(unexpected.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(unexpected.getBody()).containsEntry("message", "Internal server error");
    }
}
