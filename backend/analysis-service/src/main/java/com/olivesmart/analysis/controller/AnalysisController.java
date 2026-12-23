package com.olivesmart.analysis.controller;

import com.olivesmart.analysis.dto.AnalysisGeoJsonPage;
import com.olivesmart.analysis.dto.AnalysisRunResponse;
import com.olivesmart.analysis.dto.CreateAnalysisRequest;
import com.olivesmart.analysis.dto.MetricDto;
import com.olivesmart.analysis.dto.PagedResponse;
import com.olivesmart.analysis.dto.PixelTimelineResponse;
import com.olivesmart.analysis.entity.AnalysisRunEntity;
import com.olivesmart.analysis.service.AnalysisManagementService;
import com.olivesmart.analysis.service.AnalysisQueryService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/analyses")
public class AnalysisController {

    private final AnalysisManagementService managementService;
    private final AnalysisQueryService queryService;

    public AnalysisController(
            AnalysisManagementService managementService,
            AnalysisQueryService queryService
    ) {
        this.managementService = managementService;
        this.queryService = queryService;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasRole('AGRONOME')")
    public ResponseEntity<AnalysisRunResponse> createAnalysis(
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateAnalysisRequest request,
            Authentication authentication
    ) {
        AnalysisRunResponse created = managementService.createAnalysis(request, idempotencyKey, authentication);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(created);
    }

    @GetMapping
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<PagedResponse<AnalysisRunResponse>> listAnalyses(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @RequestParam(required = false) UUID areaId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(queryService.listAnalyses(page, size, areaId, authentication));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<AnalysisRunResponse> getAnalysis(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        return ResponseEntity.ok(queryService.getAnalysis(id, authentication));
    }

    @GetMapping("/{id}/map")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<AnalysisGeoJsonPage> getMap(
            @PathVariable UUID id,
            @RequestParam int year,
            @RequestParam int week,
            @RequestParam(required = false) String bbox,
            @RequestParam(required = false) UUID cursor,
            @RequestParam(required = false) Integer limit,
            Authentication authentication
    ) {
        return ResponseEntity.ok(queryService.getMap(id, year, week, bbox, cursor, limit, authentication));
    }

    @GetMapping("/{id}/pixels/{pixelId}")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<PixelTimelineResponse> getPixelTimeline(
            @PathVariable UUID id,
            @PathVariable UUID pixelId,
            Authentication authentication
    ) {
        return ResponseEntity.ok(queryService.getPixelTimeline(id, pixelId, authentication));
    }

    @GetMapping("/{id}/metrics")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<List<MetricDto>> getMetrics(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        return ResponseEntity.ok(queryService.getMetrics(id, authentication));
    }

    @GetMapping(value = "/{id}/export", produces = "text/csv")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<StreamingResponseBody> exportCsv(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        AnalysisRunEntity completedRun = queryService.authorizeCompletedExport(id, authentication);
        UUID runId = completedRun.getId();
        UUID activeAttemptId = completedRun.getActiveAttemptId();

        StreamingResponseBody stream = outputStream -> queryService.streamExportCsv(runId, activeAttemptId, outputStream);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"analysis-" + runId + ".csv\"")
                .body(stream);
    }
}
