package com.olivesmart.auth.repository;

import com.olivesmart.auth.entity.StudyAreaGrantEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface StudyAreaGrantRepository extends JpaRepository<StudyAreaGrantEntity, UUID> {

    boolean existsByUserIdAndAreaId(UUID userId, UUID areaId);

    Optional<StudyAreaGrantEntity> findByUserIdAndAreaId(UUID userId, UUID areaId);

    List<StudyAreaGrantEntity> findByUserIdOrderByCreatedAtAsc(UUID userId);

    List<StudyAreaGrantEntity> findByUserIdIn(List<UUID> userIds);

    long deleteByUserIdAndAreaId(UUID userId, UUID areaId);
}
