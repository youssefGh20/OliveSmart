package com.olivesmart.auth.controller;

import com.olivesmart.auth.dto.InternalAccessResponse;
import com.olivesmart.auth.service.InternalAccessService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/internal")
public class InternalAccessController {

    private final InternalAccessService accessService;

    public InternalAccessController(InternalAccessService accessService) {
        this.accessService = accessService;
    }

    @GetMapping("/access")
    @PreAuthorize("hasAuthority('TOKEN_KIND_SERVICE') and hasAuthority('SCOPE_access:read')")
    public InternalAccessResponse checkAccess(
            @RequestParam("userId") UUID userId,
            @RequestParam("areaId") UUID areaId
    ) {
        return accessService.evaluateAccess(userId, areaId);
    }
}
