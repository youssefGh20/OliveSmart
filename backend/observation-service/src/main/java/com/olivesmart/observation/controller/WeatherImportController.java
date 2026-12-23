package com.olivesmart.observation.controller;

import com.olivesmart.observation.dto.WeatherImportResultDto;
import com.olivesmart.observation.security.AreaAccessService;
import com.olivesmart.observation.service.ResourceAreaResolver;
import com.olivesmart.observation.service.WeatherImportService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/datasets")
public class WeatherImportController {

    private final WeatherImportService weatherImportService;
    private final ResourceAreaResolver areaResolver;
    private final AreaAccessService areaAccessService;

    public WeatherImportController(
            WeatherImportService weatherImportService,
            ResourceAreaResolver areaResolver,
            AreaAccessService areaAccessService
    ) {
        this.weatherImportService = weatherImportService;
        this.areaResolver = areaResolver;
        this.areaAccessService = areaAccessService;
    }

    @PostMapping(value = "/{id}/weather-imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasRole('AGRONOME')")
    public ResponseEntity<WeatherImportResultDto> importWeather(
            @PathVariable("id") UUID baseDatasetId,
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "defaultSource", required = false) String defaultSource,
            Authentication authentication
    ) throws IOException {
        UUID areaId = areaResolver.resolveDatasetAreaId(baseDatasetId);
        areaAccessService.requireAreaImport(authentication, areaId);
        WeatherImportResultDto result = weatherImportService.importWeatherCsv(baseDatasetId, file, defaultSource);
        HttpStatus status = result.createdNewVersion() ? HttpStatus.CREATED : HttpStatus.OK;
        return ResponseEntity.status(status).body(result);
    }
}
