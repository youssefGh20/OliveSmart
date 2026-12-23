package com.olivesmart.analysis.repository;

import com.olivesmart.analysis.entity.AttemptStatus;
import com.olivesmart.analysis.entity.RunAttemptEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RunAttemptRepository extends JpaRepository<RunAttemptEntity, UUID> {
    Optional<RunAttemptEntity> findByRunIdAndStatus(UUID runId, AttemptStatus status);
    Optional<RunAttemptEntity> findByIdAndRunId(UUID id, UUID runId);
    List<RunAttemptEntity> findByRunIdOrderByAttemptNumberAsc(UUID runId);
    long countByRunId(UUID runId);
}
