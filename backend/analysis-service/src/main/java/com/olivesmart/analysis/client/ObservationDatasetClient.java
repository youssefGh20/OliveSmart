package com.olivesmart.analysis.client;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public interface ObservationDatasetClient {

    record DatasetMetadata(
            UUID datasetVersion,
            UUID areaId,
            String status,
            int fromYear,
            int toYear,
            List<Integer> availableYears,
            long pixels,
            long observations,
            long validObservations,
            String sha256,
            UUID parentDatasetVersionId,
            WeatherAvailability weather
    ) {
        public record WeatherAvailability(
                boolean available,
                long days,
                LocalDate fromDate,
                LocalDate toDate,
                List<String> sources,
                String weatherSha256
        ) {}
    }

    DatasetMetadata getDataset(UUID datasetId);
}
