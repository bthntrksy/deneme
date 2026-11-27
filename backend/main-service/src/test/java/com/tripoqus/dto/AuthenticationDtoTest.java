
package com.tripoqus.dto;

import com.tripoqus.dto.request.LoginRequest;
import com.tripoqus.dto.request.LogoutRequest;
import com.tripoqus.dto.request.RefreshTokenRequest;
import com.tripoqus.dto.request.RegisterRequest;
import com.tripoqus.dto.response.AuthResponse;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class AuthenticationDtoTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {

        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void shouldAcceptValidRegisterRequest() {

        RegisterRequest request = new RegisterRequest(
            "Test User",
            "test@example.com",
            "correct-horse-battery-staple"
        );

        assertTrue(validator.validate(request).isEmpty());
    }

    @Test
    void shouldRejectInvalidEmail() {

        RegisterRequest request = new RegisterRequest(
            "Test User",
            "invalid-email",
            "correct-horse-battery-staple"
        );

        assertTrue(
            validator.validate(request)
                .stream()
                .anyMatch(error -> error.getPropertyPath()
                    .toString().equals("email"))
        );
    }

    @Test
    void shouldRejectShortPassword() {

        RegisterRequest request = new RegisterRequest(
            "Test User",
            "test@example.com",
            "short"
        );

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void shouldAcceptPasswordWithExactly72Bytes() {

        RegisterRequest request = new RegisterRequest(
            "Test User",
            "test@example.com",
            "ş".repeat(36)
        );

        assertTrue(validator.validate(request).isEmpty());
    }

    @Test
    void shouldRejectPasswordExceeding72Bytes() {

        RegisterRequest request = new RegisterRequest(
            "Test User",
            "test@example.com",
            "ş".repeat(37)
        );

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void shouldRejectBlankLoginPassword() {

        LoginRequest request = new LoginRequest(
            "test@example.com",
            ""
        );

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void shouldRejectOversizedLoginPassword() {

        LoginRequest request = new LoginRequest(
            "test@example.com",
            "a".repeat(73)
        );

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void shouldRejectBlankRefreshToken() {

        RefreshTokenRequest request =
            new RefreshTokenRequest("");

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void shouldRejectNullLogoutToken() {

        LogoutRequest request = new LogoutRequest(null);

        assertFalse(validator.validate(request).isEmpty());
    }

    @Test
    void shouldNotExposeSecretsInToString() {

        String secret = "example-secret-value";

        RegisterRequest registerRequest =
            new RegisterRequest(
                "Test User",
                "test@example.com",
                secret
            );

        LoginRequest loginRequest =
            new LoginRequest("test@example.com", secret);

        RefreshTokenRequest refreshRequest =
            new RefreshTokenRequest(secret);

        LogoutRequest logoutRequest =
            new LogoutRequest(secret);

        AuthResponse response = new AuthResponse(
            secret,
            secret,
            "Bearer",
            900,
            604800
        );

        assertFalse(registerRequest.toString().contains(secret));
        assertFalse(loginRequest.toString().contains(secret));
        assertFalse(refreshRequest.toString().contains(secret));
        assertFalse(logoutRequest.toString().contains(secret));
        assertFalse(response.toString().contains(secret));
    }
}
