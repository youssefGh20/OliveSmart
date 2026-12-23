package com.olivesmart.auth.controller;

import com.olivesmart.auth.dto.UserResponse;
import com.olivesmart.auth.exception.AuthApiException;
import com.olivesmart.auth.service.UserManagementService;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1")
public class MeController {

    private final UserManagementService userService;

    public MeController(UserManagementService userService) {
        this.userService = userService;
    }

    @GetMapping("/me")
    @PreAuthorize("hasAuthority('TOKEN_KIND_USER')")
    public UserResponse getMe(Authentication authentication) {
        UUID userId;
        try {
            userId = UUID.fromString(authentication.getName());
        } catch (IllegalArgumentException ex) {
            throw new AuthApiException(HttpStatus.UNAUTHORIZED, "Invalid subject identifier");
        }
        return userService.getCurrentUser(userId);
    }
}
