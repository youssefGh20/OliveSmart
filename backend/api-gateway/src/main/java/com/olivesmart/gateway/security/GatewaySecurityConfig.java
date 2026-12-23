package com.olivesmart.gateway.security;

import com.olivesmart.gateway.config.GatewayProperties;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.buffer.DataBuffer;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.reactive.EnableWebFluxSecurity;
import org.springframework.security.config.web.server.ServerHttpSecurity;
import org.springframework.security.core.userdetails.MapReactiveUserDetailsService;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.ReactiveJwtDecoder;
import org.springframework.security.web.server.SecurityWebFilterChain;
import org.springframework.security.web.server.ServerAuthenticationEntryPoint;
import org.springframework.security.web.server.authorization.ServerAccessDeniedHandler;
import org.springframework.security.web.server.context.NoOpServerSecurityContextRepository;
import org.springframework.security.web.server.util.matcher.OrServerWebExchangeMatcher;
import org.springframework.security.web.server.util.matcher.PathPatternParserServerWebExchangeMatcher;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.reactive.CorsConfigurationSource;
import org.springframework.web.cors.reactive.UrlBasedCorsConfigurationSource;
import reactor.core.publisher.Mono;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

/**
 * Stateless Spring Security WebFlux configuration for the API Gateway:
 * 1. /actuator/** — minimal public /actuator/health; HTTP Basic protected /actuator/prometheus & /metrics
 * 2. Explicit OAuth2/OIDC & browser login endpoints — protocol authentication enforced by Auth Service
 * 3. Protected human business APIs — RS256 JWT (iss, aud=olivesmart-api, token_kind=user, exp); deny all else
 */
@Configuration
@EnableWebFluxSecurity
public class GatewaySecurityConfig {

    @Bean
    @ConditionalOnMissingBean
    public ReactiveJwtDecoder reactiveJwtDecoder(GatewayProperties properties) {
        String jwks = fallback(properties.jwkSetUri(), "http://127.0.0.1:8083/oauth2/jwks");
        String issuer = fallback(properties.authIssuer(), "http://localhost:8080");
        String audience = fallback(properties.userAudience(), "olivesmart-api");
        return GatewayJwtValidators.humanJwtDecoder(jwks, issuer, audience);
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public MapReactiveUserDetailsService metricsUserDetailsService(
            GatewayProperties properties,
            PasswordEncoder passwordEncoder
    ) {
        String user = properties.metrics() != null && properties.metrics().username() != null
                && !properties.metrics().username().isBlank()
                ? properties.metrics().username().trim()
                : "prometheus";
        String pass = properties.metrics() != null ? properties.metrics().password() : null;
        if (pass == null || pass.isBlank()) {
            // Unusable random secret when metrics password is not configured; prevents accidental default access.
            pass = java.util.UUID.randomUUID().toString() + java.util.UUID.randomUUID();
        }
        UserDetails metricsUser = User.withUsername(user)
                .password(passwordEncoder.encode(pass))
                .roles("METRICS")
                .build();
        return new MapReactiveUserDetailsService(metricsUser);
    }

    @Bean
    @Order(1)
    public SecurityWebFilterChain actuatorSecurityChain(ServerHttpSecurity http) {
        return http
                .securityMatcher(new PathPatternParserServerWebExchangeMatcher("/actuator/**"))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .httpBasic(Customizer.withDefaults())
                .authorizeExchange(ex -> ex
                        .pathMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .pathMatchers(HttpMethod.GET, "/actuator/prometheus", "/actuator/metrics",
                                "/actuator/metrics/**", "/actuator/info").hasRole("METRICS")
                        .anyExchange().denyAll()
                )
                .build();
    }

    @Bean
    @Order(2)
    public SecurityWebFilterChain browserAuthSecurityChain(ServerHttpSecurity http) {
        // Browser navigation and HTML form endpoints (/login, /logout, /oauth2/authorize, /connect/logout).
        // Do NOT apply CorsWebFilter here: browser form POSTs may carry same-origin or Privacy/null Origin
        // headers, and CSRF protection for /login and /logout is enforced by Auth Service's _csrf token.
        var browserAuthPaths = new OrServerWebExchangeMatcher(
                new PathPatternParserServerWebExchangeMatcher("/oauth2/authorize"),
                new PathPatternParserServerWebExchangeMatcher("/connect/logout"),
                new PathPatternParserServerWebExchangeMatcher("/login"),
                new PathPatternParserServerWebExchangeMatcher("/logout"),
                new PathPatternParserServerWebExchangeMatcher("/error"),
                new PathPatternParserServerWebExchangeMatcher("/default-ui.css"),
                new PathPatternParserServerWebExchangeMatcher("/dev/callback")
        );

        return http
                .securityMatcher(browserAuthPaths)
                .cors(ServerHttpSecurity.CorsSpec::disable)
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .headers(headers -> headers
                        .referrerPolicy(rp -> rp.policy(
                                org.springframework.security.web.server.header.ReferrerPolicyServerHttpHeadersWriter
                                        .ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN
                        ))
                )
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(ex -> ex.anyExchange().permitAll())
                .build();
    }

    @Bean
    @Order(3)
    public SecurityWebFilterChain oauth2ApiSecurityChain(
            ServerHttpSecurity http,
            CorsConfigurationSource corsConfigurationSource
    ) {
        // OAuth2 / OIDC JSON & token endpoints called cross-origin by the SPA (e.g. oidc-client-ts).
        var oauthApiPaths = new OrServerWebExchangeMatcher(
                new PathPatternParserServerWebExchangeMatcher("/oauth2/token"),
                new PathPatternParserServerWebExchangeMatcher("/oauth2/jwks"),
                new PathPatternParserServerWebExchangeMatcher("/oauth2/revoke"),
                new PathPatternParserServerWebExchangeMatcher("/oauth2/introspect"),
                new PathPatternParserServerWebExchangeMatcher("/.well-known/openid-configuration"),
                new PathPatternParserServerWebExchangeMatcher("/.well-known/oauth-authorization-server"),
                new PathPatternParserServerWebExchangeMatcher("/userinfo")
        );

        return http
                .securityMatcher(oauthApiPaths)
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(ex -> ex.anyExchange().permitAll())
                .build();
    }

    @Bean
    @Order(4)
    public SecurityWebFilterChain protectedApiSecurityChain(
            ServerHttpSecurity http,
            ReactiveJwtDecoder reactiveJwtDecoder,
            CorsConfigurationSource corsConfigurationSource
    ) {
        return http
                .cors(cors -> cors.configurationSource(corsConfigurationSource))
                .csrf(ServerHttpSecurity.CsrfSpec::disable)
                .securityContextRepository(NoOpServerSecurityContextRepository.getInstance())
                .authorizeExchange(ex -> ex
                        .pathMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        .pathMatchers("/internal/**", "/eureka/**", "/config/**").denyAll()
                        .pathMatchers(
                                "/api/v1/me",
                                "/api/v1/users",
                                "/api/v1/users/**",
                                "/api/v1/areas",
                                "/api/v1/areas/**",
                                "/api/v1/datasets",
                                "/api/v1/datasets/**",
                                "/api/v1/imports",
                                "/api/v1/imports/**",
                                "/api/v1/pixels/**",
                                "/api/v1/observations/**",
                                "/api/v1/weather",
                                "/api/v1/analyses",
                                "/api/v1/analyses/**",
                                "/api/v1/models",
                                "/api/v1/alerts",
                                "/api/v1/alerts/**"
                        ).authenticated()
                        .anyExchange().denyAll()
                )
                .oauth2ResourceServer(oauth2 -> oauth2
                        .jwt(jwt -> jwt.jwtDecoder(reactiveJwtDecoder))
                        .authenticationEntryPoint(jsonUnauthorized())
                        .accessDeniedHandler(jsonForbidden())
                )
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint(jsonUnauthorized())
                        .accessDeniedHandler(jsonForbidden())
                )
                .build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource(GatewayProperties properties) {
        java.util.LinkedHashSet<String> originSet = new java.util.LinkedHashSet<>();
        if (properties.corsAllowedOrigins() != null) {
            properties.corsAllowedOrigins().stream()
                    .filter(o -> o != null && !o.isBlank())
                    .map(String::trim)
                    .forEach(originSet::add);
        }
        // Allow the Gateway's own canonical issuer origin so browser form POSTs (/login, /logout)
        // carrying Origin: http://localhost:8080 are never rejected by CORS.
        if (properties.authIssuer() != null && !properties.authIssuer().isBlank()) {
            String issuerOrigin = properties.authIssuer().trim().replaceAll("/+$", "");
            originSet.add(issuerOrigin);
            if (issuerOrigin.contains("://localhost:")) {
                originSet.add(issuerOrigin.replace("://localhost:", "://127.0.0.1:"));
            }
        }
        List<String> origins = List.copyOf(originSet);

        if (origins.stream().anyMatch("*"::equals)) {
            throw new IllegalStateException(
                    "Wildcard CORS origin '*' cannot be combined with credentialed requests");
        }

        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(origins);
        config.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(List.of(
                "Authorization",
                "Content-Type",
                "Idempotency-Key",
                "X-Correlation-Id",
                "X-Requested-With"
        ));
        config.setExposedHeaders(List.of("X-Correlation-Id", "Content-Disposition"));
        config.setAllowCredentials(true);
        config.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }

    private static ServerAuthenticationEntryPoint jsonUnauthorized() {
        return (exchange, ex) -> writeJsonError(
                exchange,
                HttpStatus.UNAUTHORIZED,
                "Unauthorized",
                "Authentication is required or the bearer token is invalid"
        );
    }

    private static ServerAccessDeniedHandler jsonForbidden() {
        return (exchange, ex) -> writeJsonError(
                exchange,
                HttpStatus.FORBIDDEN,
                "Forbidden",
                "Access to this resource is forbidden"
        );
    }

    public static Mono<Void> writeJsonError(
            org.springframework.web.server.ServerWebExchange exchange,
            HttpStatus status,
            String error,
            String message
    ) {
        var response = exchange.getResponse();
        response.setStatusCode(status);
        response.getHeaders().setContentType(MediaType.APPLICATION_JSON);
        String path = exchange.getRequest().getURI().getPath();
        String body = "{\"timestamp\":\"" + Instant.now()
                + "\",\"status\":" + status.value()
                + ",\"error\":\"" + escape(error)
                + "\",\"message\":\"" + escape(message)
                + "\",\"path\":\"" + escape(path) + "\"}";
        DataBuffer buffer = response.bufferFactory().wrap(body.getBytes(StandardCharsets.UTF_8));
        return response.writeWith(Mono.just(buffer));
    }

    private static String escape(String v) {
        return v == null ? "" : v.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String fallback(String value, String defaultValue) {
        return value == null || value.isBlank() ? defaultValue : value.trim();
    }
}
