package com.olivesmart.configserver.config;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Protects Spring Cloud Config Server endpoints with HTTP Basic authentication and
 * per-service application-name authorization so each microservice can only retrieve
 * its own configuration unless authenticated as the Config administrator.
 */
@Configuration
@EnableWebSecurity
public class ConfigServerSecurityConfig {

    private static final Set<String> KNOWN_APPS = Set.of(
            "auth-service",
            "observation-service",
            "analysis-service",
            "alert-service",
            "api-gateway",
            "discovery-server"
    );

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(
            ConfigSecurityProperties properties,
            PasswordEncoder passwordEncoder
    ) {
        List<UserDetails> users = new ArrayList<>();

        if (properties.adminUsername() != null && !properties.adminUsername().isBlank()
                && properties.adminPassword() != null && !properties.adminPassword().isBlank()) {
            users.add(User.withUsername(properties.adminUsername().trim())
                    .password(passwordEncoder.encode(properties.adminPassword()))
                    .roles("CONFIG_ADMIN")
                    .build());
        }

        if (properties.clients() != null) {
            for (Map.Entry<String, String> entry : properties.clients().entrySet()) {
                String serviceName = entry.getKey();
                String password = entry.getValue();
                if (serviceName != null && !serviceName.isBlank()
                        && password != null && !password.isBlank()) {
                    users.add(User.withUsername(serviceName.trim())
                            .password(passwordEncoder.encode(password))
                            .roles("CONFIG_CLIENT")
                            .build());
                }
            }
        }

        if (users.isEmpty()) {
            throw new IllegalStateException(
                    "At least one Config Server account must be configured via OLIVE_CONFIG_*_PASSWORD");
        }
        return new InMemoryUserDetailsManager(users);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.disable())
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .httpBasic(Customizer.withDefaults())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers(HttpMethod.GET, "/actuator/info").hasRole("CONFIG_ADMIN")
                        .requestMatchers("/actuator/**", "/encrypt/**", "/decrypt/**").denyAll()
                        .requestMatchers(HttpMethod.GET, "/**").access(serviceConfigAuthorizationManager())
                        .anyRequest().denyAll()
                );
        return http.build();
    }

    private AuthorizationManager<RequestAuthorizationContext> serviceConfigAuthorizationManager() {
        return (authenticationSupplier, context) -> {
            Authentication auth = authenticationSupplier.get();
            if (auth == null || !auth.isAuthenticated()) {
                return new AuthorizationDecision(false);
            }
            boolean isAdmin = auth.getAuthorities().stream()
                    .anyMatch(a -> "ROLE_CONFIG_ADMIN".equals(a.getAuthority()));
            if (isAdmin) {
                return new AuthorizationDecision(true);
            }

            String principal = auth.getName();
            if (!KNOWN_APPS.contains(principal)) {
                return new AuthorizationDecision(false);
            }

            String requestedApp = extractRequestedApplication(context.getRequest());
            return new AuthorizationDecision(principal.equals(requestedApp));
        };
    }

    /**
     * Resolves the application name from standard Spring Cloud Config Server paths:
     * - /{application}/{profile}[/{label}]
     * - /{application}-{profile}.(yml|yaml|properties|json)
     * - /{label}/{application}-{profile}.(yml|yaml|properties|json)
     */
    static String extractRequestedApplication(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null || path.isBlank() || path.contains("..")) {
            return null;
        }
        String trimmed = path.startsWith("/") ? path.substring(1) : path;
        String[] segments = trimmed.split("/");
        if (segments.length < 1 || segments[0].isBlank()) {
            return null;
        }

        // Direct /{application}/{profile} or /{application}/{profile}/{label}
        if (segments.length >= 2 && KNOWN_APPS.contains(segments[0])) {
            return segments[0];
        }

        // File-extension routes: /{application}-{profile}.yml or /{label}/{application}-{profile}.yml
        String last = segments[segments.length - 1];
        for (String app : KNOWN_APPS) {
            if (last.startsWith(app + "-") && (last.endsWith(".yml") || last.endsWith(".yaml")
                    || last.endsWith(".properties") || last.endsWith(".json"))) {
                return app;
            }
        }
        return null;
    }
}
