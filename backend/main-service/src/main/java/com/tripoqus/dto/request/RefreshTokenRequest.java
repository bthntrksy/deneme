package com.tripoqus.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RefreshTokenRequest(

    @NotBlank(message = "Refresh token is required")
    @Size(max = 256, message = "Refresh token is too long")
    String refreshToken

) {

    @Override
    public String toString() {
        return "RefreshTokenRequest[REDACTED]";
    }
}