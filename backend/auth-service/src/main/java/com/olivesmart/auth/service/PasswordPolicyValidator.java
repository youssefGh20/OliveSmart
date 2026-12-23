package com.olivesmart.auth.service;

import com.olivesmart.auth.exception.AuthApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Enforces email normalization and safe password length limits (minimum 12 characters,
 * maximum 72 UTF-8 bytes so BCrypt never silently truncates credentials).
 */
@Component
public class PasswordPolicyValidator {

    public static final int MIN_LENGTH = 12;
    public static final int MAX_BCRYPT_BYTES = 72;

    public String normalizeEmail(String rawEmail) {
        if (rawEmail == null || rawEmail.isBlank()) {
            throw new AuthApiException(HttpStatus.BAD_REQUEST, "Email is required");
        }
        return rawEmail.trim().toLowerCase(Locale.ROOT);
    }

    public void validatePassword(String rawPassword) {
        if (rawPassword == null || rawPassword.isBlank()) {
            throw new AuthApiException(HttpStatus.BAD_REQUEST, "Password is required");
        }
        if (rawPassword.length() < MIN_LENGTH) {
            throw new AuthApiException(
                    HttpStatus.BAD_REQUEST,
                    "Password must be at least " + MIN_LENGTH + " characters long"
            );
        }
        int utf8Bytes = rawPassword.getBytes(StandardCharsets.UTF_8).length;
        if (utf8Bytes > MAX_BCRYPT_BYTES) {
            throw new AuthApiException(
                    HttpStatus.BAD_REQUEST,
                    "Password must not exceed " + MAX_BCRYPT_BYTES + " UTF-8 bytes"
            );
        }
    }
}
