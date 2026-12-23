package com.olivesmart.observation.controller;

import com.olivesmart.observation.dto.DatasetSummary;
import com.olivesmart.observation.dto.ImportStatus;
import com.olivesmart.observation.dto.StudyAreaSummary;
import com.olivesmart.observation.security.AreaAccessService;
import com.olivesmart.observation.service.ObservationImportService;
import com.olivesmart.observation.service.ResourceAreaResolver;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class ImportController {
    private static final String DEFAULT_AREA = "00000000-0000-4000-8000-000000000001";
    private final ObservationImportService service;
    private final ResourceAreaResolver areaResolver;
    private final AreaAccessService areaAccessService;

    public ImportController(
            ObservationImportService service,
            ResourceAreaResolver areaResolver,
            AreaAccessService areaAccessService
    ) {
        this.service = service;
        this.areaResolver = areaResolver;
        this.areaAccessService = areaAccessService;
    }

    @PostMapping(value = "/imports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasRole('AGRONOME')")
    public ResponseEntity<ImportStatus> submit(
            @RequestParam("file") MultipartFile file,
            @RequestParam(value = "areaId", defaultValue = DEFAULT_AREA) UUID areaId,
            Authentication authentication
    ) throws IOException {
        areaAccessService.requireAreaImport(authentication, areaId);
        return ResponseEntity.accepted().body(service.submit(file, areaId));
    }

    @GetMapping("/imports/{id}")
    public ImportStatus get(
            @PathVariable("id") UUID id,
            Authentication authentication
    ) {
        UUID areaId = areaResolver.resolveImportJobAreaId(id);
        areaAccessService.requireAreaRead(authentication, areaId);
        return service.getStatus(id);
    }

    @GetMapping("/datasets")
    public List<DatasetSummary> datasets(
            @RequestParam(value = "areaId", required = false) UUID areaId,
            Authentication authentication
    ) {
        if (areaId != null) {
            areaAccessService.requireAreaRead(authentication, areaId);
            return service.datasets(areaId);
        }
        List<UUID> allAreaIds = areaResolver.listAllStudyAreas().stream()
                .map(StudyAreaSummary::id)
                .toList();
        Set<UUID> authorizedAreaIds = areaAccessService.filterAuthorizedAreasForRead(authentication, allAreaIds);
        return service.datasetsForAreas(authorizedAreaIds);
    }

    @GetMapping("/areas")
    public List<StudyAreaSummary> areas(Authentication authentication) {
        List<StudyAreaSummary> allAreas = areaResolver.listAllStudyAreas();
        List<UUID> allAreaIds = allAreas.stream().map(StudyAreaSummary::id).toList();
        Set<UUID> authorized = areaAccessService.filterAuthorizedAreasForRead(authentication, allAreaIds);
        return allAreas.stream().filter(a -> authorized.contains(a.id())).toList();
    }
}
