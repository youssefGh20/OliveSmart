package com.olivesmart.alert.repository;

import com.olivesmart.alert.entity.AlertReviewEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface AlertReviewRepository extends JpaRepository<AlertReviewEntity, UUID> {
    List<AlertReviewEntity> findByAlertIdOrderByCreatedAtAscIdAsc(UUID alertId);
}
