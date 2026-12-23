package com.olivesmart.alert.repository;

import com.olivesmart.alert.entity.InboxEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface InboxRepository extends JpaRepository<InboxEntity, UUID> {
}
