package com.olivesmart.alert.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "alert_review")
public class AlertReviewEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "alert_id", nullable = false, updatable = false)
    private UUID alertId;

    @Column(name = "reviewer_id", nullable = false, updatable = false)
    private UUID reviewerId;

    @Enumerated(EnumType.STRING)
    @Column(name = "verdict", nullable = false, updatable = false, length = 32)
    private ReviewVerdict verdict;

    @Column(name = "inspected_at", updatable = false)
    private LocalDate inspectedAt;

    @Column(name = "comment", nullable = false, updatable = false, columnDefinition = "TEXT")
    private String comment;

    @Column(name = "evidence_ref", updatable = false, length = 255)
    private String evidenceRef;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected AlertReviewEntity() {}

    public AlertReviewEntity(
            UUID alertId, UUID reviewerId, ReviewVerdict verdict,
            LocalDate inspectedAt, String comment, String evidenceRef
    ) {
        this.id = UUID.randomUUID();
        this.alertId = alertId;
        this.reviewerId = reviewerId;
        this.verdict = verdict;
        this.inspectedAt = inspectedAt;
        this.comment = comment;
        this.evidenceRef = evidenceRef;
        this.createdAt = Instant.now();
    }

    @PrePersist
    void onCreate() {
        if (this.id == null) this.id = UUID.randomUUID();
        if (this.createdAt == null) this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public UUID getAlertId() { return alertId; }
    public UUID getReviewerId() { return reviewerId; }
    public ReviewVerdict getVerdict() { return verdict; }
    public LocalDate getInspectedAt() { return inspectedAt; }
    public String getComment() { return comment; }
    public String getEvidenceRef() { return evidenceRef; }
    public Instant getCreatedAt() { return createdAt; }
}
