package com.olivesmart.alert.repository;

import com.olivesmart.alert.entity.AlertAuditEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AlertAuditRepository extends JpaRepository<AlertAuditEntity, UUID> {
    List<AlertAuditEntity> findByAlertIdOrderByOccurredAtAscIdAsc(UUID alertId);
}
