package com.olivesmart.discovery.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Protects Eureka registry REST endpoints and dashboard with HTTP Basic credentials from env vars.
 * CSRF is ignored only for /eureka/** because Eureka REST clients perform stateless POST/PUT/DELETE calls.
 */
@Configuration
@EnableWebSecurity
public class DiscoverySecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return PasswordEncoderFactories.createDelegatingPasswordEncoder();
    }

    @Bean
    public UserDetailsService userDetailsService(
            DiscoverySecurityProperties properties,
            PasswordEncoder passwordEncoder
    ) {
        if (properties.username() == null || properties.username().isBlank()
                || properties.password() == null || properties.password().isBlank()) {
            throw new IllegalStateException(
                    "Eureka Server credentials must be provided via OLIVE_EUREKA_USER and OLIVE_EUREKA_PASSWORD");
        }
        UserDetails client = User.withUsername(properties.username().trim())
                .password(passwordEncoder.encode(properties.password()))
                .roles("EUREKA_CLIENT")
                .build();
        return new InMemoryUserDetailsManager(client);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                .csrf(csrf -> csrf.ignoringRequestMatchers("/eureka/**"))
                .httpBasic(Customizer.withDefaults())
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET, "/actuator/health", "/actuator/health/**").permitAll()
                        .requestMatchers("/actuator/**").hasRole("EUREKA_CLIENT")
                        .anyRequest().hasRole("EUREKA_CLIENT")
                );
        return http.build();
    }
}
