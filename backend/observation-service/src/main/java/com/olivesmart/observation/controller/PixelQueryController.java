package com.olivesmart.observation.controller;

import com.olivesmart.observation.dto.SeriesPage;
import com.olivesmart.observation.security.AreaAccessService;
import com.olivesmart.observation.service.PixelQueryService;
import com.olivesmart.observation.service.ResourceAreaResolver;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/pixels")
public class PixelQueryController {

    private final PixelQueryService service;
    private final ResourceAreaResolver areaResolver;
    private final AreaAccessService areaAccessService;

    public PixelQueryController(
            PixelQueryService service,
            ResourceAreaResolver areaResolver,
            AreaAccessService areaAccessService
    ) {
        this.service = service;
        this.areaResolver = areaResolver;
        this.areaAccessService = areaAccessService;
    }

    @GetMapping("/{id}/series")
    public SeriesPage getSeries(
            @PathVariable("id") UUID id,
            @RequestParam("datasetVersion") UUID datasetVersion,
            @RequestParam(defaultValue = "2020") int fromYear,
            @RequestParam(defaultValue = "2024") int toYear,
            @RequestParam(defaultValue = "0") int cursor,
            @RequestParam(defaultValue = "100") int limit,
            Authentication authentication
    ) {
        UUID areaId = areaResolver.resolveDatasetAreaId(datasetVersion);
        areaAccessService.requireAreaRead(authentication, areaId);
        return service.getSeries(
                id,
                datasetVersion,
                fromYear,
                toYear,
                cursor,
                limit
        );
    }
}
