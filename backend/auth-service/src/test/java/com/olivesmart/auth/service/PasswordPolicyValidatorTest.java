package com.olivesmart.auth.service;

import com.olivesmart.auth.exception.AuthApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PasswordPolicyValidatorTest {

    private final PasswordPolicyValidator validator = new PasswordPolicyValidator();

    @Test
    void normalizesEmailByTrimmingAndLowercasing() {
        assertThat(validator.normalizeEmail("  Admin.User@OliveSmart.MA  "))
                .isEqualTo("admin.user@olivesmart.ma");
    }

    @Test
    void rejectsPasswordsShorterThan12Characters() {
        assertThatThrownBy(() -> validator.validatePassword("Short123!"))
                .isInstanceOf(AuthApiException.class)
                .extracting(ex -> ((AuthApiException) ex).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void rejectsPasswordsExceeding72Utf8BytesWithoutSilentTruncation() {
        String ascii73 = "A".repeat(73);
        assertThatThrownBy(() -> validator.validatePassword(ascii73))
                .isInstanceOf(AuthApiException.class)
                .extracting(ex -> ((AuthApiException) ex).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);

        // Multi-byte UTF-8 characters (2 bytes each: 37 * 2 = 74 bytes > 72)
        String multiByte = "é".repeat(37);
        assertThatThrownBy(() -> validator.validatePassword(multiByte))
                .isInstanceOf(AuthApiException.class)
                .extracting(ex -> ((AuthApiException) ex).getStatus())
                .isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void acceptsValidPasswordWithinBounds() {
        assertThatCode(() -> validator.validatePassword("StrongOlive#2026")).doesNotThrowAnyException();
        assertThatCode(() -> validator.validatePassword("A".repeat(72))).doesNotThrowAnyException();
    }
}
