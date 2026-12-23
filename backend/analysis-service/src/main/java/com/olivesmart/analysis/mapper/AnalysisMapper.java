package com.olivesmart.analysis.mapper;

import com.olivesmart.analysis.client.MlModelRegistryClient;
import com.olivesmart.analysis.dto.AnalysisRunResponse;
import com.olivesmart.analysis.dto.ModelManifestResponse;
import com.olivesmart.analysis.entity.AnalysisRunEntity;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class AnalysisMapper {

    public AnalysisRunResponse toRunResponse(AnalysisRunEntity run, String manifestChecksum) {
        return new AnalysisRunResponse(
                run.getId(),
                run.getAreaId(),
                run.getDatasetVersion(),
                run.getModelVersion(),
                run.getModelManifestId(),
                manifestChecksum,
                run.getRequestedBy(),
                run.getFromYear(),
                run.getFromWeek(),
                run.getToYear(),
                run.getToWeek(),
                run.getStatus().name(),
                run.getProgress(),
                run.getMaxAttempts(),
                run.getErrorCode(),
                run.getErrorMessage(),
                run.getCreatedAt(),
                run.getStartedAt(),
                run.getCompletedAt()
        );
    }

    public ModelManifestResponse toModelResponse(MlModelRegistryClient.ModelManifest manifest) {
        return new ModelManifestResponse(
                manifest.modelVersion(),
                manifest.manifestChecksum(),
                manifest.description(),
                manifest.requiresWeather(),
                manifest.minHistoryYears(),
                manifest.detectorIds() != null ? manifest.detectorIds() : List.of(),
                manifest.predictorIds() != null ? manifest.predictorIds() : List.of()
        );
    }
}
