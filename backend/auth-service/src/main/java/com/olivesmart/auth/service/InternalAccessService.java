package com.olivesmart.auth.service;

import com.olivesmart.auth.dto.InternalAccessResponse;
import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.UserEntity;
import com.olivesmart.auth.repository.StudyAreaGrantRepository;
import com.olivesmart.auth.repository.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Authoritative live check for downstream microservices verifying whether a user is enabled
 * and holds an active study-area grant, returning the user's current roles from the database.
 */
@Service
public class InternalAccessService {

    private final UserRepository userRepository;
    private final StudyAreaGrantRepository grantRepository;

    public InternalAccessService(
            UserRepository userRepository,
            StudyAreaGrantRepository grantRepository
    ) {
        this.userRepository = userRepository;
        this.grantRepository = grantRepository;
    }

    @Transactional(readOnly = true)
    public InternalAccessResponse evaluateAccess(UUID userId, UUID areaId) {
        if (userId == null || areaId == null) {
            return new InternalAccessResponse(false, List.of());
        }

        Optional<UserEntity> userOpt = userRepository.findById(userId);
        if (userOpt.isEmpty()) {
            return new InternalAccessResponse(false, List.of());
        }

        UserEntity user = userOpt.get();
        if (!user.isEnabled()) {
            return new InternalAccessResponse(false, List.of());
        }

        if (!grantRepository.existsByUserIdAndAreaId(userId, areaId)) {
            return new InternalAccessResponse(false, List.of());
        }

        List<String> roles = user.getRoles().stream()
                .map(RoleEntity::getName)
                .map(Enum::name)
                .sorted()
                .toList();

        return new InternalAccessResponse(true, roles);
    }
}
