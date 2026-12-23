package com.olivesmart.observation.config;

import com.olivesmart.observation.security.ObservationJwtValidators;
import com.olivesmart.observation.security.OliveJwtAuthenticationConverter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/**
 * Ordered OAuth2 Resource Server security filter chains for Observation Service:
 * 1. /internal/** — technical service JWTs only (aud=olivesmart-internal, token_kind=service)
 * 2. /api/v1/**   — human access JWTs only (aud=olivesmart-api, token_kind=user, never ID tokens)
 * 3. /**          — minimal /actuator/health open locally, all other routes denied by default
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class ObservationSecurityConfig {

    @Bean("humanJwtDecoder")
    public JwtDecoder humanJwtDecoder(ObservationAuthProperties properties) {
        String jwkSetUri = fallback(properties.jwkSetUri(), "http://127.0.0.1:8083/oauth2/jwks");
        String issuer = fallback(properties.issuer(), "http://127.0.0.1:8083");
        String audience = fallback(properties.userAudience(), "olivesmart-api");
        return ObservationJwtValidators.humanJwtDecoder(jwkSetUri, issuer, audience);
    }

    @Bean("internalJwtDecoder")
    public JwtDecoder internalJwtDecoder(ObservationAuthProperties properties) {
        String jwkSetUri = fallback(properties.jwkSetUri(), "http://127.0.0.1:8083/oauth2/jwks");
        String issuer = fallback(properties.issuer(), "http://127.0.0.1:8083");
        String audience = fallback(properties.internalAudience(), "olivesmart-internal");
        return ObservationJwtValidators.internalJwtDecoder(jwkSetUri, issuer, audience);
    }

    @Bean
    @Order(1)
    public SecurityFilterChain internalEndpointsFilterChain(
            HttpSecurity http,
            @Qualifier("internalJwtDecoder") JwtDecoder internalJwtDecoder
    ) throws Exception {
        OliveJwtAuthenticationConverter converter = new OliveJwtAuthenticationConverter();
        http
                .securityMatcher("/internal/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/internal/areas/*")
                        .access(AuthorizationManagers.allOf(
                                AuthorityAuthorizationManager.hasAuthority(
                                        OliveJwtAuthenticationConverter.AUTHORITY_SERVICE_TOKEN),
                                AuthorityAuthorizationManager.hasAuthority("SCOPE_area:read")
                        ))
                        .requestMatchers(HttpMethod.GET,
                                "/internal/datasets/*",
                                "/internal/datasets/*/observations",
                                "/internal/datasets/*/weather")
                        .access(AuthorizationManagers.allOf(
                                AuthorityAuthorizationManager.hasAuthority(
                                        OliveJwtAuthenticationConverter.AUTHORITY_SERVICE_TOKEN),
                                AuthorityAuthorizationManager.hasAuthority("SCOPE_dataset:read")
                        ))
                        .anyRequest().denyAll()
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(internalJwtDecoder)
                                .jwtAuthenticationConverter(converter)
                        )
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                );
        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain humanApiFilterChain(
            HttpSecurity http,
            @Qualifier("humanJwtDecoder") JwtDecoder humanJwtDecoder,
            CorsConfigurationSource corsConfigurationSource
    ) throws Exception {
        OliveJwtAuthenticationConverter converter = new OliveJwtAuthenticationConverter();
        var humanReadAccess = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasAuthority(
                        OliveJwtAuthenticationConverter.AUTHORITY_HUMAN_TOKEN),
                AuthorityAuthorizationManager.hasAnyRole("ADMIN", "AGRONOME", "LECTEUR")
        );
        var humanImportAccess = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasAuthority(
                        OliveJwtAuthenticationConverter.AUTHORITY_HUMAN_TOKEN),
                AuthorityAuthorizationManager.hasRole("AGRONOME")
        );

        http
                .securityMatcher("/api/v1/**")
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.POST, "/api/v1/imports").access(humanImportAccess)
                        .requestMatchers(HttpMethod.POST, "/api/v1/datasets/*/weather-imports").access(humanImportAccess)
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/areas",
                                "/api/v1/datasets",
                                "/api/v1/datasets/*/stats",
                                "/api/v1/datasets/*/weather",
                                "/api/v1/observations/map",
                                "/api/v1/observations/status",
                                "/api/v1/pixels/*/series",
                                "/api/v1/imports/*")
                        .access(humanReadAccess)
                        .anyRequest().denyAll()
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt
                                .decoder(humanJwtDecoder)
                                .jwtAuthenticationConverter(converter)
                        )
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                );
        return http.build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain defaultHealthAndDenyFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .anyRequest().denyAll()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                );
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(ObservationAuthProperties properties) {
        List<String> origins = properties.corsAllowedOrigins() == null
                ? List.of()
                : properties.corsAllowedOrigins().stream()
                .filter(o -> o != null && !o.isBlank())
                .toList();

        if (origins.stream().anyMatch("*"::equals)) {
            throw new IllegalStateException("Wildcard CORS origin '*' cannot be combined with credentialed requests");
        }

        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(origins);
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "X-Correlation-Id", "X-Requested-With"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    private static String fallback(String value, String defaultValue) {
        return (value == null || value.isBlank()) ? defaultValue : value;
    }

    private static AuthenticationEntryPoint jsonUnauthorizedEntryPoint() {
        return (request, response, authException) -> writeJsonError(
                response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized",
                "Authentication is required or the bearer token is invalid", request.getRequestURI());
    }

    private static AccessDeniedHandler jsonForbiddenHandler() {
        return (request, response, accessDeniedException) -> writeJsonError(
                response, HttpServletResponse.SC_FORBIDDEN, "Forbidden",
                "Insufficient permissions to access this resource", request.getRequestURI());
    }

    private static void writeJsonError(
            HttpServletResponse response, int status, String error, String message, String path
    ) throws IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String body = "{\"timestamp\":\"" + Instant.now()
                + "\",\"status\":" + status
                + ",\"error\":\"" + escape(error)
                + "\",\"message\":\"" + escape(message)
                + "\",\"path\":\"" + escape(path) + "\"}";
        response.getWriter().write(body);
    }

    private static String escape(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
