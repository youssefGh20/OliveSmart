package com.olivesmart.alert.mapper;

import com.olivesmart.alert.dto.AlertDetailDto;
import com.olivesmart.alert.dto.AlertReviewDto;
import com.olivesmart.alert.dto.AlertSummaryDto;
import com.olivesmart.alert.entity.AlertEntity;
import com.olivesmart.alert.entity.AlertReviewEntity;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AlertMapper {

    public AlertSummaryDto toSummary(AlertEntity e) {
        return new AlertSummaryDto(
                e.getId(),
                e.getRunId(),
                e.getAreaId(),
                e.getPixelId(),
                e.getWeekStart(),
                e.getLongitude(),
                e.getLatitude(),
                e.getSeverity().name(),
                e.getStatus().name(),
                e.getRevision(),
                e.getCreatedAt()
        );
    }

    public AlertReviewDto toReviewDto(AlertReviewEntity r) {
        return new AlertReviewDto(
                r.getId(),
                r.getReviewerId(),
                r.getVerdict().name(),
                r.getInspectedAt(),
                r.getComment(),
                r.getEvidenceRef(),
                r.getCreatedAt()
        );
    }

    public AlertDetailDto toDetail(AlertEntity e, List<AlertReviewEntity> reviews) {
        return new AlertDetailDto(
                e.getId(),
                e.getRunId(),
                e.getAreaId(),
                e.getPixelId(),
                e.getWeekStart(),
                e.getLongitude(),
                e.getLatitude(),
                e.getSeverity().name(),
                e.getStatus().name(),
                e.getRevision(),
                e.getCreatedAt(),
                reviews.stream().map(this::toReviewDto).toList()
        );
    }
}
