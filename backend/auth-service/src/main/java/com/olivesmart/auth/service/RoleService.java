package com.olivesmart.auth.service;

import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.RoleName;
import com.olivesmart.auth.exception.AuthApiException;
import com.olivesmart.auth.repository.RoleRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Service
public class RoleService {

    private final RoleRepository roleRepository;

    public RoleService(RoleRepository roleRepository) {
        this.roleRepository = roleRepository;
    }

    public Set<RoleEntity> resolveRoles(Collection<String> rawRoleNames) {
        if (rawRoleNames == null || rawRoleNames.isEmpty()) {
            throw new AuthApiException(HttpStatus.BAD_REQUEST, "At least one valid role is required");
        }
        Set<RoleName> requested = new LinkedHashSet<>();
        for (String raw : rawRoleNames) {
            try {
                requested.add(RoleName.fromString(raw));
            } catch (IllegalArgumentException ex) {
                throw new AuthApiException(HttpStatus.BAD_REQUEST, "Unknown role: " + raw);
            }
        }
        List<RoleEntity> found = roleRepository.findByNameIn(requested);
        if (found.size() != requested.size()) {
            throw new AuthApiException(HttpStatus.BAD_REQUEST, "One or more roles are not configured");
        }
        return new LinkedHashSet<>(found);
    }
}
