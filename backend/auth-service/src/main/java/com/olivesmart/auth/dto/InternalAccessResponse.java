package com.olivesmart.auth.dto;

import java.util.List;

public record InternalAccessResponse(
        boolean allowed,
        List<String> roles
) {}
