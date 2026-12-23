package com.olivesmart.alert.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "alert")
public class AlertEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "run_id", nullable = false, updatable = false)
    private UUID runId;

    @Column(name = "area_id", nullable = false, updatable = false)
    private UUID areaId;

    @Column(name = "pixel_id", nullable = false, updatable = false)
    private UUID pixelId;

    @Column(name = "week_start", nullable = false, updatable = false)
    private LocalDate weekStart;

    @Column(name = "longitude", nullable = false, updatable = false)
    private double longitude;

    @Column(name = "latitude", nullable = false, updatable = false)
    private double latitude;

    @Enumerated(EnumType.STRING)
    @Column(name = "severity", nullable = false, length = 32)
    private AlertSeverity severity;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private AlertStatus status;

    @Version
    @Column(name = "revision", nullable = false)
    private int revision;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AlertEntity() {}

    public AlertEntity(
            UUID id, UUID runId, UUID areaId, UUID pixelId, LocalDate weekStart,
            double longitude, double latitude
    ) {
        this.id = id;
        this.runId = runId;
        this.areaId = areaId;
        this.pixelId = pixelId;
        this.weekStart = weekStart;
        this.longitude = longitude;
        this.latitude = latitude;
        this.severity = AlertSeverity.PRIORITY;
        this.status = AlertStatus.OPEN;
        this.revision = 0;
    }

    @PrePersist
    void onCreate() {
        if (this.id == null) this.id = UUID.randomUUID();
        if (this.createdAt == null) this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getRunId() { return runId; }
    public UUID getAreaId() { return areaId; }
    public UUID getPixelId() { return pixelId; }
    public LocalDate getWeekStart() { return weekStart; }
    public double getLongitude() { return longitude; }
    public double getLatitude() { return latitude; }
    public AlertSeverity getSeverity() { return severity; }
    public AlertStatus getStatus() { return status; }
    public void setStatus(AlertStatus status) { this.status = status; }
    public int getRevision() { return revision; }
    public Instant getCreatedAt() { return createdAt; }
}
