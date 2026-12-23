package com.olivesmart.analysis.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "analysis_run")
public class AnalysisRunEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "area_id", nullable = false)
    private UUID areaId;

    @Column(name = "dataset_version", nullable = false)
    private UUID datasetVersion;

    @Column(name = "model_version", nullable = false, length = 64)
    private String modelVersion;

    @Column(name = "model_manifest_id", nullable = false)
    private UUID modelManifestId;

    @Column(name = "requested_by", nullable = false)
    private UUID requestedBy;

    @Column(name = "from_year", nullable = false)
    private short fromYear;

    @Column(name = "from_week", nullable = false)
    private short fromWeek;

    @Column(name = "to_year", nullable = false)
    private short toYear;

    @Column(name = "to_week", nullable = false)
    private short toWeek;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private AnalysisStatus status;

    @Column(name = "progress", nullable = false)
    private short progress;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_hash", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String requestHash;

    @Column(name = "active_attempt_id")
    private UUID activeAttemptId;

    @Column(name = "max_attempts", nullable = false)
    private short maxAttempts;

    @Column(name = "error_code", length = 64)
    private String errorCode;

    @Column(name = "error_message", columnDefinition = "TEXT")
    private String errorMessage;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "completed_at")
    private Instant completedAt;

    protected AnalysisRunEntity() {}

    public AnalysisRunEntity(
            UUID id, UUID areaId, UUID datasetVersion, String modelVersion, UUID modelManifestId,
            UUID requestedBy, int fromYear, int fromWeek, int toYear, int toWeek,
            String idempotencyKey, String requestHash, int maxAttempts
    ) {
        this.id = id;
        this.areaId = areaId;
        this.datasetVersion = datasetVersion;
        this.modelVersion = modelVersion;
        this.modelManifestId = modelManifestId;
        this.requestedBy = requestedBy;
        this.fromYear = (short) fromYear;
        this.fromWeek = (short) fromWeek;
        this.toYear = (short) toYear;
        this.toWeek = (short) toWeek;
        this.status = AnalysisStatus.QUEUED;
        this.progress = 0;
        this.idempotencyKey = idempotencyKey;
        this.requestHash = requestHash;
        this.maxAttempts = (short) maxAttempts;
    }

    @PrePersist
    void onCreate() {
        if (this.id == null) this.id = UUID.randomUUID();
        if (this.createdAt == null) this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getAreaId() { return areaId; }
    public UUID getDatasetVersion() { return datasetVersion; }
    public String getModelVersion() { return modelVersion; }
    public UUID getModelManifestId() { return modelManifestId; }
    public UUID getRequestedBy() { return requestedBy; }
    public short getFromYear() { return fromYear; }
    public short getFromWeek() { return fromWeek; }
    public short getToYear() { return toYear; }
    public short getToWeek() { return toWeek; }
    public AnalysisStatus getStatus() { return status; }
    public void setStatus(AnalysisStatus status) { this.status = status; }
    public short getProgress() { return progress; }
    public void setProgress(short progress) { this.progress = progress; }
    public String getIdempotencyKey() { return idempotencyKey; }
    public String getRequestHash() { return requestHash; }
    public UUID getActiveAttemptId() { return activeAttemptId; }
    public void setActiveAttemptId(UUID activeAttemptId) { this.activeAttemptId = activeAttemptId; }
    public short getMaxAttempts() { return maxAttempts; }
    public String getErrorCode() { return errorCode; }
    public void setErrorCode(String errorCode) { this.errorCode = errorCode; }
    public String getErrorMessage() { return errorMessage; }
    public void setErrorMessage(String errorMessage) { this.errorMessage = errorMessage; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getStartedAt() { return startedAt; }
    public void setStartedAt(Instant startedAt) { this.startedAt = startedAt; }
    public Instant getCompletedAt() { return completedAt; }
    public void setCompletedAt(Instant completedAt) { this.completedAt = completedAt; }
}
