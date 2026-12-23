package com.olivesmart.analysis.controller;

import com.olivesmart.analysis.dto.AnalysisRunResponse;
import com.olivesmart.analysis.dto.ClaimRunRequest;
import com.olivesmart.analysis.dto.ClaimRunResponse;
import com.olivesmart.analysis.dto.CompleteRunRequest;
import com.olivesmart.analysis.dto.FailRunRequest;
import com.olivesmart.analysis.dto.HeartbeatRequest;
import com.olivesmart.analysis.dto.HeartbeatResponse;
import com.olivesmart.analysis.dto.PriorityPageResponse;
import com.olivesmart.analysis.dto.SubmitBatchRequest;
import com.olivesmart.analysis.dto.SubmitBatchResponse;
import com.olivesmart.analysis.service.AnalysisQueryService;
import com.olivesmart.analysis.service.RunExecutionService;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/internal")
public class InternalRunController {

    private final RunExecutionService executionService;
    private final AnalysisQueryService queryService;

    public InternalRunController(
            RunExecutionService executionService,
            AnalysisQueryService queryService
    ) {
        this.executionService = executionService;
        this.queryService = queryService;
    }

    @PostMapping("/runs/{id}/claim")
    @PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_run:execute')")
    public ResponseEntity<ClaimRunResponse> claim(
            @PathVariable UUID id,
            @Valid @RequestBody ClaimRunRequest request
    ) {
        return ResponseEntity.ok(executionService.claim(id, request));
    }

    @PostMapping("/runs/{id}/heartbeat")
    @PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_run:execute')")
    public ResponseEntity<HeartbeatResponse> heartbeat(
            @PathVariable UUID id,
            @Valid @RequestBody HeartbeatRequest request
    ) {
        return ResponseEntity.ok(executionService.heartbeat(id, request));
    }

    @PutMapping("/runs/{id}/batches/{batchId}")
    @PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_run:execute')")
    public ResponseEntity<SubmitBatchResponse> submitBatch(
            @PathVariable UUID id,
            @PathVariable String batchId,
            @Valid @RequestBody SubmitBatchRequest request
    ) {
        return ResponseEntity.ok(executionService.submitBatch(id, batchId, request));
    }

    @PostMapping("/runs/{id}/complete")
    @PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_run:execute')")
    public ResponseEntity<AnalysisRunResponse> complete(
            @PathVariable UUID id,
            @Valid @RequestBody CompleteRunRequest request
    ) {
        return ResponseEntity.ok(executionService.complete(id, request));
    }

    @PostMapping("/runs/{id}/fail")
    @PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_run:execute')")
    public ResponseEntity<AnalysisRunResponse> fail(
            @PathVariable UUID id,
            @Valid @RequestBody FailRunRequest request
    ) {
        return ResponseEntity.ok(executionService.fail(id, request));
    }

    @GetMapping("/analyses/{id}/priorities")
    @PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_result:read')")
    public ResponseEntity<PriorityPageResponse> getPriorities(
            @PathVariable UUID id,
            @RequestParam(required = false) String priority,
            @RequestParam(required = false) Integer year,
            @RequestParam(required = false) Integer week,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit
    ) {
        return ResponseEntity.ok(queryService.getInternalPriorities(id, priority, year, week, cursor, limit));
    }
}
