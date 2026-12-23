package com.olivesmart.analysis.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "model_manifest_metadata")
public class ModelManifestMetadataEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "model_version", nullable = false, length = 64)
    private String modelVersion;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "manifest_checksum", nullable = false, length = 64, columnDefinition = "CHAR(64)")
    private String manifestChecksum;

    @Column(name = "manifest_json", nullable = false, columnDefinition = "TEXT")
    private String manifestJson;

    @Column(name = "requires_weather", nullable = false)
    private boolean requiresWeather;

    @Column(name = "min_history_years", nullable = false)
    private int minHistoryYears;

    @Column(name = "detector_ids", nullable = false, columnDefinition = "TEXT")
    private String detectorIds;

    @Column(name = "predictor_ids", nullable = false, columnDefinition = "TEXT")
    private String predictorIds;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    protected ModelManifestMetadataEntity() {}

    public ModelManifestMetadataEntity(
            UUID id, String modelVersion, String manifestChecksum, String manifestJson,
            boolean requiresWeather, int minHistoryYears, String detectorIds, String predictorIds
    ) {
        this.id = id;
        this.modelVersion = modelVersion;
        this.manifestChecksum = manifestChecksum;
        this.manifestJson = manifestJson;
        this.requiresWeather = requiresWeather;
        this.minHistoryYears = minHistoryYears;
        this.detectorIds = detectorIds;
        this.predictorIds = predictorIds;
    }

    @PrePersist
    void onCreate() {
        if (this.id == null) this.id = UUID.randomUUID();
        if (this.createdAt == null) this.createdAt = Instant.now();
    }

    public UUID getId() { return id; }
    public String getModelVersion() { return modelVersion; }
    public String getManifestChecksum() { return manifestChecksum; }
    public String getManifestJson() { return manifestJson; }
    public boolean isRequiresWeather() { return requiresWeather; }
    public int getMinHistoryYears() { return minHistoryYears; }
    public String getDetectorIds() { return detectorIds; }
    public String getPredictorIds() { return predictorIds; }
    public Instant getCreatedAt() { return createdAt; }
}
