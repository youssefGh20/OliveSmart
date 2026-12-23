package com.olivesmart.analysis.controller;

import com.olivesmart.analysis.dto.ModelManifestResponse;
import com.olivesmart.analysis.service.ModelCatalogService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/models")
public class ModelController {

    private final ModelCatalogService modelCatalogService;

    public ModelController(ModelCatalogService modelCatalogService) {
        this.modelCatalogService = modelCatalogService;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasAnyRole('ADMIN','AGRONOME','LECTEUR')")
    public ResponseEntity<List<ModelManifestResponse>> listModels() {
        return ResponseEntity.ok(modelCatalogService.listAvailableModels());
    }
}
