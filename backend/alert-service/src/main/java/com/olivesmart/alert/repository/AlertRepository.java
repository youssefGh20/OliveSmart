package com.olivesmart.alert.repository;

import com.olivesmart.alert.entity.AlertEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AlertRepository extends JpaRepository<AlertEntity, UUID> {
    long countByRunId(UUID runId);
}
