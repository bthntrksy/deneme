package com.tripoqus.dto.response;

public record AuthResponse(

    String accessToken,
    String refreshToken,
    String tokenType,
    long expiresIn,
    long refreshExpiresIn

) {

    @Override
    public String toString() {
        return "AuthResponse[tokens=REDACTED]";
    }
}