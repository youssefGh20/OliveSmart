package com.olivesmart.auth.service;

import com.olivesmart.auth.config.AuthProperties;
import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.RoleName;
import com.olivesmart.auth.entity.UserEntity;
import com.olivesmart.auth.repository.RoleRepository;
import com.olivesmart.auth.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Idempotently creates the first administrator when explicitly enabled via environment variables.
 * Never overwrites an existing administrator password and never logs credentials.
 */
@Component
@Order(2)
public class AdminBootstrapRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrapRunner.class);

    private final AuthProperties properties;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordPolicyValidator passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;

    public AdminBootstrapRunner(
            AuthProperties properties,
            UserRepository userRepository,
            RoleRepository roleRepository,
            PasswordPolicyValidator passwordPolicy,
            PasswordEncoder passwordEncoder,
            AuditService auditService
    ) {
        this.properties = properties;
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        AuthProperties.Bootstrap bootstrap = properties.bootstrap();
        if (bootstrap == null || !bootstrap.enabled()) {
            return;
        }

        if (userRepository.countEnabledByRole(RoleName.ADMIN) > 0) {
            log.info("Bootstrap administrator skipped: an active ADMIN account already exists.");
            return;
        }

        String normalizedEmail = passwordPolicy.normalizeEmail(bootstrap.adminEmail());
        if (userRepository.existsByEmail(normalizedEmail)) {
            log.warn("Bootstrap administrator skipped: account '{}' already exists (password preserved).",
                    normalizedEmail);
            return;
        }

        passwordPolicy.validatePassword(bootstrap.adminPassword());

        RoleEntity adminRole = roleRepository.findByName(RoleName.ADMIN)
                .orElseThrow(() -> new IllegalStateException("ADMIN role missing from database"));

        UserEntity admin = new UserEntity(
                UUID.randomUUID(),
                "System",
                "Administrator",
                normalizedEmail,
                passwordEncoder.encode(bootstrap.adminPassword()),
                true
        );
        admin.setRoles(Set.of(adminRole));
        UserEntity saved = userRepository.save(admin);

        auditService.recordInCurrentTransaction(
                "BOOTSTRAP_ADMIN_CREATED",
                "SYSTEM_BOOTSTRAP",
                saved.getId().toString(),
                Map.of("email", saved.getEmail())
        );
        log.info("Created initial bootstrap administrator account '{}' (id={}).",
                saved.getEmail(), saved.getId());
    }
}
