package com.olivesmart.auth.repository;

import com.olivesmart.auth.entity.RoleName;
import com.olivesmart.auth.entity.UserEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserRepository extends JpaRepository<UserEntity, UUID> {

    Optional<UserEntity> findByEmail(String email);

    boolean existsByEmail(String email);

    @Query("SELECT COUNT(DISTINCT u.id) FROM UserEntity u JOIN u.roles r WHERE u.enabled = true AND r.name = :roleName")
    long countEnabledByRole(@Param("roleName") RoleName roleName);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT u FROM UserEntity u JOIN u.roles r WHERE u.enabled = true AND r.name = :roleName")
    List<UserEntity> findEnabledByRoleForUpdate(@Param("roleName") RoleName roleName);
}
