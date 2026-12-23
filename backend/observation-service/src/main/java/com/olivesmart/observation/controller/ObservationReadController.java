package com.olivesmart.observation.controller;

import com.olivesmart.observation.dto.DatasetStatisticsDto;
import com.olivesmart.observation.dto.GeoJsonPage;
import com.olivesmart.observation.dto.InternalWeatherResponseDto;
import com.olivesmart.observation.security.AreaAccessService;
import com.olivesmart.observation.service.InternalDatasetService;
import com.olivesmart.observation.service.ObservationReadService;
import com.olivesmart.observation.service.ResourceAreaResolver;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class ObservationReadController {
    private final ObservationReadService service;
    private final InternalDatasetService internalDatasetService;
    private final ResourceAreaResolver areaResolver;
    private final AreaAccessService areaAccessService;

    public ObservationReadController(
            ObservationReadService service,
            InternalDatasetService internalDatasetService,
            ResourceAreaResolver areaResolver,
            AreaAccessService areaAccessService
    ) {
        this.service = service;
        this.internalDatasetService = internalDatasetService;
        this.areaResolver = areaResolver;
        this.areaAccessService = areaAccessService;
    }

    @GetMapping("/observations/map")
    public GeoJsonPage getMap(
            @RequestParam("datasetVersion") UUID datasetVersion,
            @RequestParam("year") int year,
            @RequestParam("week") int week,
            @RequestParam(value = "bbox", required = false) String bbox,
            @RequestParam(value = "cursor", required = false) UUID cursor,
            @RequestParam(value = "limit", defaultValue = "1000") int limit,
            Authentication authentication
    ) {
        // Resolve authoritative area from DB first so swapping datasetVersion UUID cannot bypass area grants.
        UUID areaId = areaResolver.resolveDatasetAreaId(datasetVersion);
        areaAccessService.requireAreaRead(authentication, areaId);
        return service.getMap(datasetVersion, year, week, bbox, cursor, limit);
    }

    @GetMapping("/datasets/{id}/stats")
    public DatasetStatisticsDto getStatistics(
            @PathVariable("id") UUID id,
            Authentication authentication
    ) {
        UUID areaId = areaResolver.resolveDatasetAreaId(id);
        areaAccessService.requireAreaRead(authentication, areaId);
        return service.getStatistics(id);
    }

    @GetMapping("/datasets/{id}/weather")
    public InternalWeatherResponseDto getWeather(
            @PathVariable("id") UUID id,
            @RequestParam(value = "fromDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate fromDate,
            @RequestParam(value = "toDate", required = false)
            @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate toDate,
            Authentication authentication
    ) {
        UUID areaId = areaResolver.resolveDatasetAreaId(id);
        areaAccessService.requireAreaRead(authentication, areaId);
        return internalDatasetService.getWeather(id, fromDate, toDate);
    }
}
