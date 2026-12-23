package com.olivesmart.alert.client;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface AnalysisPriorityClient {

    /**
     * Raised when Analysis Service responds 409 Conflict (analysis is not COMPLETED, e.g. FAILED/RUNNING)
     * or 404 Not Found.
     */
    class NonCompletedAnalysisException extends RuntimeException {
        public NonCompletedAnalysisException(String message) {
            super(message);
        }
    }

    record PriorityPage(
            UUID analysisId,
            UUID areaId,
            UUID datasetVersion,
            String modelVersion,
            int count,
            String nextCursor,
            List<PriorityItem> items
    ) {}

    record PriorityItem(
            UUID pixelId,
            int year,
            int week,
            LocalDate weekStart,
            double longitude,
            double latitude,
            boolean evaluable,
            String abstentionReason,
            Integer consensus,
            String priority
    ) {}

    PriorityPage fetchPriorities(UUID runId, String cursor, int limit);
}
