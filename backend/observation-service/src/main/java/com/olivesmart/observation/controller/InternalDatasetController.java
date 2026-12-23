package com.olivesmart.observation.controller;

import com.olivesmart.observation.dto.InternalDatasetMetadataDto;
import com.olivesmart.observation.dto.InternalObservationPageDto;
import com.olivesmart.observation.dto.InternalWeatherResponseDto;
import com.olivesmart.observation.service.InternalDatasetService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Internal read-only data APIs for the future Analysis and ML services.
 * Protected by technical service tokens carrying scope dataset:read.
 */
@RestController
@RequestMapping("/internal/datasets")
@PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_dataset:read')")
public class InternalDatasetController {

    private final InternalDatasetService service;

    public InternalDatasetController(InternalDatasetService service) {
        this.service = service;
    }

    @GetMapping("/{datasetId}")
    public InternalDatasetMetadataDto getDataset(@PathVariable("datasetId") UUID datasetId) {
        return service.getDatasetMetadata(datasetId);
    }

    @GetMapping("/{datasetId}/observations")
    public InternalObservationPageDto getObservations(
            @PathVariable("datasetId") UUID datasetId,
            @RequestParam(value = "fromYear", required = false) Integer fromYear,
            @RequestParam(value = "toYear", required = false) Integer toYear,
            @RequestParam(value = "cursorPixelId", required = false) UUID cursorPixelId,
            @RequestParam(value = "cursorYear", required = false) Integer cursorYear,
            @RequestParam(value = "cursorWeek", required = false) Integer cursorWeek,
            @RequestParam(value = "limit", defaultValue = "1000") int limit
    ) {
        return service.getObservations(
                datasetId, fromYear, toYear, cursorPixelId, cursorYear, cursorWeek, limit);
    }

    @GetMapping("/{datasetId}/weather")
    public InternalWeatherResponseDto getWeather(
            @PathVariable("datasetId") UUID datasetId,
            @RequestParam(value = "fromDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(value = "toDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate
    ) {
        return service.getWeather(datasetId, fromDate, toDate);
    }
}
