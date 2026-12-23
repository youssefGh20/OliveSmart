package com.olivesmart.auth.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(
        name = "study_area_grants",
        uniqueConstraints = @UniqueConstraint(name = "study_area_grants_user_id_area_id_key", columnNames = {"user_id", "area_id"})
)
public class StudyAreaGrantEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "user_id", nullable = false, updatable = false)
    private UUID userId;

    @Column(name = "area_id", nullable = false, updatable = false)
    private UUID areaId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected StudyAreaGrantEntity() {
    }

    public StudyAreaGrantEntity(UUID userId, UUID areaId) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.areaId = areaId;
        this.createdAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (this.id == null) {
            this.id = UUID.randomUUID();
        }
        if (this.createdAt == null) {
            this.createdAt = Instant.now();
        }
    }

    public UUID getId() {
        return id;
    }

    public UUID getUserId() {
        return userId;
    }

    public UUID getAreaId() {
        return areaId;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
