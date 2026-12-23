package com.olivesmart.observation.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * GeoJSON FeatureCollection, with pagination and dataset metadata.
 * Coordinates use [longitude, latitude] in WGS84.
 */
public record GeoJsonPage(
        String type,
        UUID datasetVersion,
        int year,
        int week,
        LocalDate weekStart,
        int count,
        UUID nextCursor,
        List<Feature> features
) {
    public record Feature(String type, UUID id, PointGeometry geometry, PixelProperties properties) {}

    public record PointGeometry(String type, List<Double> coordinates) {}

    public record PixelProperties(
            UUID pixelId,
            String sourcePixelId,
            LocalDate sceneDate,
            Float ndvi,
            Float ndre,
            Float ndwi,
            Float savi,
            boolean valid
    ) {}
}
