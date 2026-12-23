package com.olivesmart.analysis.repository;

import com.olivesmart.analysis.entity.AnalysisRunEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface AnalysisRunRepository extends JpaRepository<AnalysisRunEntity, UUID> {

    Optional<AnalysisRunEntity> findByRequestedByAndIdempotencyKey(UUID requestedBy, String idempotencyKey);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM AnalysisRunEntity r WHERE r.id = :id")
    Optional<AnalysisRunEntity> findByIdForUpdate(@Param("id") UUID id);

    @Query("SELECT DISTINCT r.areaId FROM AnalysisRunEntity r")
    List<UUID> findDistinctAreaIds();

    Page<AnalysisRunEntity> findByAreaIdIn(Collection<UUID> areaIds, Pageable pageable);
}
