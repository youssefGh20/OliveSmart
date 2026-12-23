package com.olivesmart.auth.repository;

import com.olivesmart.auth.entity.AuditEventEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AuditEventRepository extends JpaRepository<AuditEventEntity, UUID> {

    List<AuditEventEntity> findByEventTypeOrderByCreatedAtDesc(String eventType);

    List<AuditEventEntity> findByTargetIdOrderByCreatedAtDesc(String targetId);
}
