package com.olivesmart.alert.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "inbox")
public class InboxEntity {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private InboxStatus status;

    @Column(name = "cursor", length = 128)
    private String cursor;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    protected InboxEntity() {}

    public InboxEntity(UUID eventId, UUID runId) {
        this.eventId = eventId;
        this.runId = runId;
        this.status = InboxStatus.PROCESSING;
        this.receivedAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (this.receivedAt == null) this.receivedAt = Instant.now();
    }

    public UUID getEventId() { return eventId; }
    public UUID getRunId() { return runId; }
    public InboxStatus getStatus() { return status; }
    public void setStatus(InboxStatus status) { this.status = status; }
    public String getCursor() { return cursor; }
    public void setCursor(String cursor) { this.cursor = cursor; }
    public Instant getReceivedAt() { return receivedAt; }
}
