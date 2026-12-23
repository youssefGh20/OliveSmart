package com.olivesmart.auth.mapper;

import com.olivesmart.auth.dto.StudyAreaGrantResponse;
import com.olivesmart.auth.dto.UserResponse;
import com.olivesmart.auth.entity.RoleEntity;
import com.olivesmart.auth.entity.StudyAreaGrantEntity;
import com.olivesmart.auth.entity.UserEntity;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class UserMapper {

    public UserResponse toUserResponse(UserEntity user, List<UUID> areaIds) {
        List<String> roles = user.getRoles().stream()
                .map(RoleEntity::getName)
                .map(Enum::name)
                .sorted()
                .toList();
        return new UserResponse(
                user.getId(),
                user.getFirstName(),
                user.getLastName(),
                user.getEmail(),
                user.isEnabled(),
                roles,
                List.copyOf(areaIds),
                user.getCreatedAt(),
                user.getUpdatedAt()
        );
    }

    public StudyAreaGrantResponse toGrantResponse(StudyAreaGrantEntity grant) {
        return new StudyAreaGrantResponse(
                grant.getId(),
                grant.getUserId(),
                grant.getAreaId(),
                grant.getCreatedAt()
        );
    }
}
