package com.olivesmart.analysis.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "inbox_event")
public class InboxEventEntity {

    @Id
    @Column(name = "event_id", nullable = false, updatable = false)
    private UUID eventId;

    @Column(name = "event_type", nullable = false, length = 100)
    private String eventType;

    @Column(name = "producer", length = 100)
    private String producer;

    @Column(name = "received_at", nullable = false, updatable = false)
    private Instant receivedAt;

    protected InboxEventEntity() {}

    public InboxEventEntity(UUID eventId, String eventType, String producer) {
        this.eventId = eventId;
        this.eventType = eventType;
        this.producer = producer;
        this.receivedAt = Instant.now();
    }

    public UUID getEventId() { return eventId; }
    public String getEventType() { return eventType; }
    public String getProducer() { return producer; }
    public Instant getReceivedAt() { return receivedAt; }
}
