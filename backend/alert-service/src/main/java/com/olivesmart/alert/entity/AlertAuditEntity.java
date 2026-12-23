package com.olivesmart.alert.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "alert_audit")
public class AlertAuditEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "alert_id", nullable = false, updatable = false)
    private UUID alertId;

    @Column(name = "actor_id", updatable = false)
    private UUID actorId;

    @Column(name = "action", nullable = false, updatable = false, length = 64)
    private String action;

    @Column(name = "occurred_at", nullable = false, updatable = false)
    private Instant occurredAt;

    protected AlertAuditEntity() {}

    public AlertAuditEntity(UUID alertId, UUID actorId, String action) {
        this.id = UUID.randomUUID();
        this.alertId = alertId;
        this.actorId = actorId;
        this.action = action;
        this.occurredAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (this.id == null) this.id = UUID.randomUUID();
        if (this.occurredAt == null) this.occurredAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getAlertId() { return alertId; }
    public UUID getActorId() { return actorId; }
    public String getAction() { return action; }
    public Instant getOccurredAt() { return occurredAt; }
}
