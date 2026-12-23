package com.olivesmart.analysis.config;

import com.olivesmart.analysis.security.AnalysisJwtValidators;
import com.olivesmart.analysis.security.OliveJwtAuthenticationConverter;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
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

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class AnalysisSecurityConfig {

    @Bean("humanJwtDecoder")
    @ConditionalOnMissingBean(name = "humanJwtDecoder")
    public JwtDecoder humanJwtDecoder(AnalysisProperties properties) {
        return AnalysisJwtValidators.humanJwtDecoder(
                fallback(properties.jwkSetUri(), "http://127.0.0.1:8083/oauth2/jwks"),
                fallback(properties.authIssuer(), "http://127.0.0.1:8083"),
                fallback(properties.userAudience(), "olivesmart-api"));
    }

    @Bean("internalJwtDecoder")
    @ConditionalOnMissingBean(name = "internalJwtDecoder")
    public JwtDecoder internalJwtDecoder(AnalysisProperties properties) {
        return AnalysisJwtValidators.internalJwtDecoder(
                fallback(properties.jwkSetUri(), "http://127.0.0.1:8083/oauth2/jwks"),
                fallback(properties.authIssuer(), "http://127.0.0.1:8083"),
                fallback(properties.internalAudience(), "olivesmart-internal"));
    }

    @Bean
    @Order(1)
    public SecurityFilterChain internalApiFilterChain(
            HttpSecurity http,
            @Qualifier("internalJwtDecoder") JwtDecoder internalJwtDecoder
    ) throws Exception {
        OliveJwtAuthenticationConverter converter = new OliveJwtAuthenticationConverter();
        var runExecute = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasAuthority(OliveJwtAuthenticationConverter.AUTHORITY_SERVICE_TOKEN),
                AuthorityAuthorizationManager.hasAuthority("SCOPE_run:execute")
        );
        var resultRead = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasAuthority(OliveJwtAuthenticationConverter.AUTHORITY_SERVICE_TOKEN),
                AuthorityAuthorizationManager.hasAuthority("SCOPE_result:read")
        );

        http
                .securityMatcher("/internal/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST,
                                "/internal/runs/*/claim",
                                "/internal/runs/*/heartbeat",
                                "/internal/runs/*/complete",
                                "/internal/runs/*/fail")
                        .access(runExecute)
                        .requestMatchers(HttpMethod.PUT, "/internal/runs/*/batches/*")
                        .access(runExecute)
                        .requestMatchers(HttpMethod.GET, "/internal/analyses/*/priorities")
                        .access(resultRead)
                        .anyRequest().denyAll()
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.decoder(internalJwtDecoder).jwtAuthenticationConverter(converter))
                        .authenticationEntryPoint(jsonUnauthorized())
                        .accessDeniedHandler(jsonForbidden())
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonUnauthorized())
                        .accessDeniedHandler(jsonForbidden())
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
        var humanRead = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasAuthority(OliveJwtAuthenticationConverter.AUTHORITY_HUMAN_TOKEN),
                AuthorityAuthorizationManager.hasAnyRole("ADMIN", "AGRONOME", "LECTEUR")
        );
        var humanAnalyze = AuthorizationManagers.allOf(
                AuthorityAuthorizationManager.hasAuthority(OliveJwtAuthenticationConverter.AUTHORITY_HUMAN_TOKEN),
                AuthorityAuthorizationManager.hasRole("AGRONOME")
        );

        http
                .securityMatcher("/api/v1/**")
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.POST, "/api/v1/analyses").access(humanAnalyze)
                        .requestMatchers(HttpMethod.GET,
                                "/api/v1/analyses",
                                "/api/v1/analyses/*",
                                "/api/v1/analyses/*/map",
                                "/api/v1/analyses/*/pixels/*",
                                "/api/v1/analyses/*/metrics",
                                "/api/v1/analyses/*/export",
                                "/api/v1/models")
                        .access(humanRead)
                        .anyRequest().denyAll()
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.decoder(humanJwtDecoder).jwtAuthenticationConverter(converter))
                        .authenticationEntryPoint(jsonUnauthorized())
                        .accessDeniedHandler(jsonForbidden())
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonUnauthorized())
                        .accessDeniedHandler(jsonForbidden())
                );
        return http.build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain healthAndDefaultDenyFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .anyRequest().denyAll()
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonUnauthorized())
                        .accessDeniedHandler(jsonForbidden())
                );
        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(AnalysisProperties properties) {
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
        configuration.setAllowedHeaders(List.of("Authorization", "Content-Type", "Idempotency-Key", "X-Correlation-Id", "X-Requested-With"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    private static String fallback(String val, String def) {
        return (val == null || val.isBlank()) ? def : val;
    }

    private static AuthenticationEntryPoint jsonUnauthorized() {
        return (req, res, ex) -> writeJsonError(res, HttpServletResponse.SC_UNAUTHORIZED,
                "Unauthorized", "Authentication is required or the bearer token is invalid", req.getRequestURI());
    }

    private static AccessDeniedHandler jsonForbidden() {
        return (req, res, ex) -> writeJsonError(res, HttpServletResponse.SC_FORBIDDEN,
                "Forbidden", "Insufficient permissions to access this resource", req.getRequestURI());
    }

    private static void writeJsonError(
            HttpServletResponse res, int status, String error, String message, String path
    ) throws IOException {
        res.setStatus(status);
        res.setCharacterEncoding(StandardCharsets.UTF_8.name());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.getWriter().write("{\"timestamp\":\"" + Instant.now()
                + "\",\"status\":" + status
                + ",\"error\":\"" + escape(error)
                + "\",\"message\":\"" + escape(message)
                + "\",\"path\":\"" + escape(path) + "\"}");
    }

    private static String escape(String v) {
        return v == null ? "" : v.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
