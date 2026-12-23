package com.olivesmart.auth.service;

import com.olivesmart.auth.dto.CreateUserRequest;
import com.olivesmart.auth.dto.PagedResponse;
import com.olivesmart.auth.dto.UpdateUserRolesRequest;
import com.olivesmart.auth.dto.UpdateUserStatusRequest;
import com.olivesmart.auth.dto.UserResponse;
import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.RoleName;
import com.olivesmart.auth.entity.StudyAreaGrantEntity;
import com.olivesmart.auth.entity.UserEntity;
import com.olivesmart.auth.exception.AuthApiException;
import com.olivesmart.auth.mapper.UserMapper;
import com.olivesmart.auth.repository.StudyAreaGrantRepository;
import com.olivesmart.auth.repository.UserRepository;
import com.olivesmart.auth.security.AuthorizationRevocationService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
public class UserManagementService {

    private static final int MAX_PAGE_SIZE = 100;

    private final UserRepository userRepository;
    private final StudyAreaGrantRepository grantRepository;
    private final RoleService roleService;
    private final PasswordPolicyValidator passwordPolicy;
    private final PasswordEncoder passwordEncoder;
    private final AuthorizationRevocationService revocationService;
    private final AuditService auditService;
    private final UserMapper userMapper;

    public UserManagementService(
            UserRepository userRepository,
            StudyAreaGrantRepository grantRepository,
            RoleService roleService,
            PasswordPolicyValidator passwordPolicy,
            PasswordEncoder passwordEncoder,
            AuthorizationRevocationService revocationService,
            AuditService auditService,
            UserMapper userMapper
    ) {
        this.userRepository = userRepository;
        this.grantRepository = grantRepository;
        this.roleService = roleService;
        this.passwordPolicy = passwordPolicy;
        this.passwordEncoder = passwordEncoder;
        this.revocationService = revocationService;
        this.auditService = auditService;
        this.userMapper = userMapper;
    }

    @Transactional(readOnly = true)
    public UserResponse getCurrentUser(UUID userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthApiException(HttpStatus.UNAUTHORIZED, "User account not found"));
        if (!user.isEnabled()) {
            throw new AuthApiException(HttpStatus.FORBIDDEN, "User account is disabled");
        }
        return toUserResponse(user);
    }

    @Transactional
    public UserResponse createUser(CreateUserRequest request, String actorId) {
        String normalizedEmail = passwordPolicy.normalizeEmail(request.email());
        if (userRepository.existsByEmail(normalizedEmail)) {
            throw new AuthApiException(HttpStatus.CONFLICT, "An account with this email already exists");
        }
        passwordPolicy.validatePassword(request.password());
        Set<RoleEntity> roles = roleService.resolveRoles(request.roles());

        UserEntity user = new UserEntity(
                UUID.randomUUID(),
                request.firstName().trim(),
                request.lastName().trim(),
                normalizedEmail,
                passwordEncoder.encode(request.password()),
                true
        );
        user.setRoles(roles);
        UserEntity saved = userRepository.save(user);

        List<String> roleNames = roles.stream().map(r -> r.getName().name()).sorted().toList();
        auditService.recordInCurrentTransaction(
                "USER_CREATED",
                actorId,
                saved.getId().toString(),
                Map.of("email", saved.getEmail(), "roles", String.join(",", roleNames))
        );
        return userMapper.toUserResponse(saved, List.of());
    }

    @Transactional(readOnly = true)
    public PagedResponse<UserResponse> listUsers(int page, int size) {
        if (page < 0) {
            throw new AuthApiException(HttpStatus.BAD_REQUEST, "Page index must be >= 0");
        }
        if (size < 1 || size > MAX_PAGE_SIZE) {
            throw new AuthApiException(HttpStatus.BAD_REQUEST, "Page size must be between 1 and " + MAX_PAGE_SIZE);
        }

        Page<UserEntity> result = userRepository.findAll(
                PageRequest.of(page, size, Sort.by(Sort.Direction.ASC, "createdAt", "id"))
        );
        List<UUID> userIds = result.getContent().stream().map(UserEntity::getId).toList();
        Map<UUID, List<UUID>> grantsByUser = userIds.isEmpty()
                ? Map.of()
                : grantRepository.findByUserIdIn(userIds).stream()
                .collect(Collectors.groupingBy(
                        StudyAreaGrantEntity::getUserId,
                        Collectors.mapping(StudyAreaGrantEntity::getAreaId, Collectors.toList())
                ));

        List<UserResponse> items = result.getContent().stream()
                .map(u -> userMapper.toUserResponse(u, grantsByUser.getOrDefault(u.getId(), List.of())))
                .toList();

        return new PagedResponse<>(
                items,
                result.getNumber(),
                result.getSize(),
                result.getTotalElements(),
                result.getTotalPages()
        );
    }

    @Transactional(readOnly = true)
    public UserResponse getUserById(UUID userId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthApiException(HttpStatus.NOT_FOUND, "User not found"));
        return toUserResponse(user);
    }

    @Transactional
    public UserResponse updateUserRoles(UUID userId, UpdateUserRolesRequest request, String actorId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthApiException(HttpStatus.NOT_FOUND, "User not found"));

        Set<RoleEntity> newRoles = roleService.resolveRoles(request.roles());
        boolean currentlyAdmin = user.hasRole(RoleName.ADMIN);
        boolean willBeAdmin = newRoles.stream().anyMatch(r -> r.getName() == RoleName.ADMIN);

        if (user.isEnabled() && currentlyAdmin && !willBeAdmin) {
            ensureAnotherActiveAdminExists(user.getId());
        }

        user.setRoles(newRoles);
        UserEntity saved = userRepository.save(user);

        // Revoke persisted refresh authorizations so role changes take effect cleanly on next token issuance.
        revocationService.revokeAllForUser(saved.getId());

        List<String> roleNames = newRoles.stream().map(r -> r.getName().name()).sorted().toList();
        auditService.recordInCurrentTransaction(
                "USER_ROLES_UPDATED",
                actorId,
                saved.getId().toString(),
                Map.of("roles", String.join(",", roleNames))
        );
        return toUserResponse(saved);
    }

    @Transactional
    public UserResponse updateUserStatus(UUID userId, UpdateUserStatusRequest request, String actorId) {
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new AuthApiException(HttpStatus.NOT_FOUND, "User not found"));

        boolean targetEnabled = Boolean.TRUE.equals(request.enabled());
        if (user.isEnabled() && !targetEnabled && user.hasRole(RoleName.ADMIN)) {
            ensureAnotherActiveAdminExists(user.getId());
        }

        user.setEnabled(targetEnabled);
        UserEntity saved = userRepository.save(user);

        if (!targetEnabled) {
            revocationService.revokeAllForUser(saved.getId());
        }

        auditService.recordInCurrentTransaction(
                "USER_STATUS_UPDATED",
                actorId,
                saved.getId().toString(),
                Map.of("enabled", targetEnabled)
        );
        return toUserResponse(saved);
    }

    private void ensureAnotherActiveAdminExists(UUID excludedUserId) {
        List<UserEntity> activeAdmins = userRepository.findEnabledByRoleForUpdate(RoleName.ADMIN);
        long otherActiveAdmins = activeAdmins.stream()
                .filter(admin -> !admin.getId().equals(excludedUserId))
                .count();
        if (otherActiveAdmins == 0) {
            throw new AuthApiException(
                    HttpStatus.CONFLICT,
                    "Cannot disable or remove ADMIN role from the last active administrator"
            );
        }
    }

    private UserResponse toUserResponse(UserEntity user) {
        List<UUID> areaIds = grantRepository.findByUserIdOrderByCreatedAtAsc(user.getId()).stream()
                .map(StudyAreaGrantEntity::getAreaId)
                .toList();
        return userMapper.toUserResponse(user, areaIds);
    }
}
