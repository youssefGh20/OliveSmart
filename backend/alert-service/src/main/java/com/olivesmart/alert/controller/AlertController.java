package com.olivesmart.alert.controller;

import com.olivesmart.alert.dto.AlertDetailDto;
import com.olivesmart.alert.dto.AlertPageResponse;
import com.olivesmart.alert.dto.AlertStatsDto;
import com.olivesmart.alert.dto.ReviewAlertRequest;
import com.olivesmart.alert.service.AlertService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/alerts")
public class AlertController {

    private final AlertService alertService;

    public AlertController(AlertService alertService) {
        this.alertService = alertService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<AlertPageResponse> listAlerts(
            @RequestParam UUID areaId,
            @RequestParam(required = false) UUID runId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            Authentication authentication
    ) {
        return ResponseEntity.ok(alertService.listAlerts(areaId, runId, status, from, to, cursor, limit, authentication));
    }

    @GetMapping("/stats")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<AlertStatsDto> getAlertStats(
            @RequestParam UUID areaId,
            @RequestParam(required = false) UUID runId,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            Authentication authentication
    ) {
        return ResponseEntity.ok(alertService.getAlertStats(areaId, runId, from, to, authentication));
    }

    @GetMapping(value = "/export", produces = "text/csv")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<StreamingResponseBody> exportCsv(
            @RequestParam UUID areaId,
            @RequestParam(required = false) UUID runId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            Authentication authentication
    ) {
        AlertService.ExportSpec spec = alertService.authorizeExport(areaId, runId, status, from, to, authentication);
        StreamingResponseBody stream = outputStream -> alertService.streamExportCsv(spec, outputStream);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("text/csv; charset=UTF-8"))
                .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"alerts-" + areaId + ".csv\"")
                .body(stream);
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<AlertDetailDto> getAlertDetail(
            @PathVariable UUID id,
            Authentication authentication
    ) {
        return ResponseEntity.ok(alertService.getAlertDetail(id, authentication));
    }

    @PatchMapping("/{id}/review")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasRole('AGRONOME')")
    public ResponseEntity<AlertDetailDto> reviewAlert(
            @PathVariable UUID id,
            @Valid @RequestBody ReviewAlertRequest request,
            Authentication authentication
    ) {
        return ResponseEntity.ok(alertService.reviewAlert(id, request, authentication));
    }
}
