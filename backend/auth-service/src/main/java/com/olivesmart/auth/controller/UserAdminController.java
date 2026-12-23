package com.olivesmart.auth.controller;

import com.olivesmart.auth.dto.CreateUserRequest;
import com.olivesmart.auth.dto.PagedResponse;
import com.olivesmart.auth.dto.StudyAreaGrantResponse;
import com.olivesmart.auth.dto.UpdateUserRolesRequest;
import com.olivesmart.auth.dto.UpdateUserStatusRequest;
import com.olivesmart.auth.dto.UserResponse;
import com.olivesmart.auth.service.StudyAreaGrantService;
import com.olivesmart.auth.service.UserManagementService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/users")
@PreAuthorize("hasAuthority('TOKEN_KIND_USER') and hasRole('ADMIN')")
public class UserAdminController {

    private final UserManagementService userService;
    private final StudyAreaGrantService grantService;

    public UserAdminController(
            UserManagementService userService,
            StudyAreaGrantService grantService
    ) {
        this.userService = userService;
        this.grantService = grantService;
    }

    @PostMapping
    public ResponseEntity<UserResponse> createUser(
            @Valid @RequestBody CreateUserRequest request,
            Authentication authentication
    ) {
        UserResponse created = userService.createUser(request, authentication.getName());
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping
    public PagedResponse<UserResponse> listUsers(
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size
    ) {
        return userService.listUsers(page, size);
    }

    @GetMapping("/{id}")
    public UserResponse getUser(@PathVariable("id") UUID id) {
        return userService.getUserById(id);
    }

    @PutMapping("/{id}/roles")
    public UserResponse updateRoles(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateUserRolesRequest request,
            Authentication authentication
    ) {
        return userService.updateUserRoles(id, request, authentication.getName());
    }

    @PatchMapping("/{id}/status")
    public UserResponse updateStatus(
            @PathVariable("id") UUID id,
            @Valid @RequestBody UpdateUserStatusRequest request,
            Authentication authentication
    ) {
        return userService.updateUserStatus(id, request, authentication.getName());
    }

    @PutMapping("/{id}/areas/{areaId}")
    public StudyAreaGrantResponse grantStudyArea(
            @PathVariable("id") UUID id,
            @PathVariable("areaId") UUID areaId,
            Authentication authentication
    ) {
        return grantService.grantArea(id, areaId, authentication.getName());
    }

    @DeleteMapping("/{id}/areas/{areaId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void revokeStudyArea(
            @PathVariable("id") UUID id,
            @PathVariable("areaId") UUID areaId,
            Authentication authentication
    ) {
        grantService.revokeArea(id, areaId, authentication.getName());
    }
}
