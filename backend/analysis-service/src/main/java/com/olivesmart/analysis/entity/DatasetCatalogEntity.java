package com.olivesmart.analysis.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "dataset_catalog")
public class DatasetCatalogEntity {

    @Id
    @Column(name = "dataset_version", nullable = false)
    private UUID datasetVersion;

    @Column(name = "parent_dataset_version")
    private UUID parentDatasetVersion;

    @Column(name = "area_id", nullable = false)
    private UUID areaId;

    @Column(name = "status", nullable = false, length = 20)
    private String status;

    @Column(name = "row_count", nullable = false)
    private long rowCount;

    @Column(name = "valid_count", nullable = false)
    private long validCount;

    @Column(name = "pixel_count", nullable = false)
    private long pixelCount;

    @Column(name = "weather_days", nullable = false)
    private long weatherDays;

    @Column(name = "last_event_id", nullable = false)
    private UUID lastEventId;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected DatasetCatalogEntity() {}

    public DatasetCatalogEntity(
            UUID datasetVersion, UUID parentDatasetVersion, UUID areaId, String status,
            long rowCount, long validCount, long pixelCount, long weatherDays, UUID lastEventId
    ) {
        this.datasetVersion = datasetVersion;
        this.parentDatasetVersion = parentDatasetVersion;
        this.areaId = areaId;
        this.status = status;
        this.rowCount = rowCount;
        this.validCount = validCount;
        this.pixelCount = pixelCount;
        this.weatherDays = weatherDays;
        this.lastEventId = lastEventId;
        this.updatedAt = Instant.now();
    }

    public UUID getDatasetVersion() { return datasetVersion; }
    public UUID getParentDatasetVersion() { return parentDatasetVersion; }
    public UUID getAreaId() { return areaId; }
    public String getStatus() { return status; }
    public long getRowCount() { return rowCount; }
    public long getValidCount() { return validCount; }
    public long getPixelCount() { return pixelCount; }
    public long getWeatherDays() { return weatherDays; }
    public UUID getLastEventId() { return lastEventId; }
    public Instant getUpdatedAt() { return updatedAt; }
}
