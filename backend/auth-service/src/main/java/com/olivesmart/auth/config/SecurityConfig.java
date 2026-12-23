package com.olivesmart.auth.config;

import com.olivesmart.auth.security.AuthorizationRevocationService;
import com.olivesmart.auth.security.JwtDecoderFactory;
import com.olivesmart.auth.security.OliveJwtAuthenticationConverter;
import com.olivesmart.auth.security.OliveOidcUserInfoMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorityAuthorizationManager;
import org.springframework.security.authorization.AuthorizationManagers;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.util.matcher.MediaTypeRequestMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/**
 * Ordered Spring Security filter chains isolating:
 * 1. OAuth2 / OIDC Authorization Server protocol endpoints
 * 2. Internal machine-to-machine APIs (/internal/**)
 * 3. Human stateless bearer-token REST APIs (/api/v1/**)
 * 4. Browser-based login, logout, consent and Actuator health
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final AuthProperties properties;
    private final JwtDecoderFactory jwtDecoderFactory;
    private final OliveOidcUserInfoMapper oidcUserInfoMapper;
    private final AuthorizationRevocationService revocationService;

    public SecurityConfig(
            AuthProperties properties,
            JwtDecoderFactory jwtDecoderFactory,
            OliveOidcUserInfoMapper oidcUserInfoMapper,
            AuthorizationRevocationService revocationService
    ) {
        this.properties = properties;
        this.jwtDecoderFactory = jwtDecoderFactory;
        this.oidcUserInfoMapper = oidcUserInfoMapper;
        this.revocationService = revocationService;
    }

    @Bean
    @Order(1)
    public SecurityFilterChain authorizationServerSecurityFilterChain(HttpSecurity http) throws Exception {
        OAuth2AuthorizationServerConfigurer authorizationServerConfigurer =
                new OAuth2AuthorizationServerConfigurer();

        http
                .securityMatcher(authorizationServerConfigurer.getEndpointsMatcher())
                .with(authorizationServerConfigurer, authorizationServer ->
                        authorizationServer.oidc(oidc -> oidc
                                .userInfoEndpoint(userInfo -> userInfo.userInfoMapper(oidcUserInfoMapper))
                        )
                )
                .authorizeHttpRequests(authorize -> authorize.anyRequest().authenticated())
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt.decoder(jwtDecoderFactory.humanApiDecoder()))
                )
                .exceptionHandling(exceptions -> exceptions
                        .defaultAuthenticationEntryPointFor(
                                new LoginUrlAuthenticationEntryPoint("/login"),
                                new MediaTypeRequestMatcher(MediaType.TEXT_HTML)
                        )
                );

        return http.build();
    }

    @Bean
    @Order(2)
    public SecurityFilterChain internalApiSecurityFilterChain(HttpSecurity http) throws Exception {
        OliveJwtAuthenticationConverter jwtConverter = new OliveJwtAuthenticationConverter();
        http
                .securityMatcher("/internal/**")
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/internal/access")
                        .access(AuthorizationManagers.allOf(
                                AuthorityAuthorizationManager.hasAuthority(
                                        OliveJwtAuthenticationConverter.AUTHORITY_SERVICE_TOKEN),
                                AuthorityAuthorizationManager.hasAuthority("SCOPE_access:read")
                        ))
                        .anyRequest().denyAll()
                )
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoderFactory.internalServiceDecoder())
                                .jwtAuthenticationConverter(jwtConverter)
                        )
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                )
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                );

        return http.build();
    }

    @Bean
    @Order(3)
    public SecurityFilterChain humanRestApiSecurityFilterChain(HttpSecurity http) throws Exception {
        OliveJwtAuthenticationConverter jwtConverter = new OliveJwtAuthenticationConverter();
        http
                .securityMatcher("/api/v1/**")
                .cors(cors -> cors.configurationSource(corsConfigurationSource()))
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/api/v1/me")
                        .hasAuthority(OliveJwtAuthenticationConverter.AUTHORITY_HUMAN_TOKEN)
                        .requestMatchers("/api/v1/users/**")
                        .access(AuthorizationManagers.allOf(
                                AuthorityAuthorizationManager.hasAuthority(
                                        OliveJwtAuthenticationConverter.AUTHORITY_HUMAN_TOKEN),
                                AuthorityAuthorizationManager.hasRole("ADMIN")
                        ))
                        .anyRequest().denyAll()
                )
                .oauth2ResourceServer(resourceServer -> resourceServer
                        .jwt(jwt -> jwt
                                .decoder(jwtDecoderFactory.humanApiDecoder())
                                .jwtAuthenticationConverter(jwtConverter)
                        )
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                )
                .exceptionHandling(exceptions -> exceptions
                        .authenticationEntryPoint(jsonUnauthorizedEntryPoint())
                        .accessDeniedHandler(jsonForbiddenHandler())
                );

        return http.build();
    }

    @Bean
    @Order(4)
    public SecurityFilterChain defaultBrowserSecurityFilterChain(HttpSecurity http) throws Exception {
        // CSRF protection remains enabled for browser-based login, logout, and consent flows.
        // Do NOT enable CorsFilter on HTML form login/logout routes so browser form POSTs with
        // same-origin or Privacy/null Origin headers are never rejected with 403 Invalid CORS request.
        http
                .cors(cors -> cors.disable())
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/login", "/error", "/dev/callback", "/default-ui.css").permitAll()
                        .anyRequest().authenticated()
                )
                .formLogin(form -> form.defaultSuccessUrl("http://localhost:5173/", false))
                .logout(logout -> logout
                        .addLogoutHandler((request, response, authentication) -> {
                            if (authentication != null && authentication.getName() != null) {
                                revocationService.revokeAllForPrincipal(authentication.getName());
                            }
                        })
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("JSESSIONID")
                );

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        java.util.LinkedHashSet<String> originSet = new java.util.LinkedHashSet<>();
        if (properties.cors() != null && properties.cors().allowedOrigins() != null) {
            properties.cors().allowedOrigins().stream()
                    .filter(o -> o != null && !o.isBlank())
                    .map(String::trim)
                    .forEach(originSet::add);
        }
        // Allow the canonical public issuer origin (e.g. http://localhost:8080 via API Gateway)
        // so proxied browser POST /login and /logout form submissions carrying Origin are accepted.
        if (properties.issuer() != null && !properties.issuer().isBlank()) {
            String issuerOrigin = properties.issuer().trim().replaceAll("/+$", "");
            originSet.add(issuerOrigin);
            if (issuerOrigin.contains("://localhost:")) {
                originSet.add(issuerOrigin.replace("://localhost:", "://127.0.0.1:"));
            }
        }
        List<String> origins = List.copyOf(originSet);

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

    private static AuthenticationEntryPoint jsonUnauthorizedEntryPoint() {
        return (request, response, authException) ->
                writeJsonError(response, HttpServletResponse.SC_UNAUTHORIZED, "Unauthorized",
                        "Authentication is required or the bearer token is invalid", request.getRequestURI());
    }

    private static AccessDeniedHandler jsonForbiddenHandler() {
        return (request, response, accessDeniedException) ->
                writeJsonError(response, HttpServletResponse.SC_FORBIDDEN, "Forbidden",
                        "Insufficient permissions to access this resource", request.getRequestURI());
    }

    private static void writeJsonError(
            HttpServletResponse response, int status, String error, String message, String path
    ) throws java.io.IOException {
        response.setStatus(status);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        String body = "{\"timestamp\":\"" + Instant.now()
                + "\",\"status\":" + status
                + ",\"error\":\"" + escapeJson(error)
                + "\",\"message\":\"" + escapeJson(message)
                + "\",\"path\":\"" + escapeJson(path) + "\"}";
        response.getWriter().write(body);
    }

    private static String escapeJson(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
