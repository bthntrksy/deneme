package com.tripoqus.dto.request;

import com.tripoqus.validation.Utf8ByteLength;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record LoginRequest(

    @NotBlank(message = "Email is required")
    @Email(message = "Email must be valid")
    @Size(max = 255, message = "Email is too long")
    String email,

    @NotBlank(message = "Password is required")
    @Utf8ByteLength(
        max = 72,
        message = "Password must not exceed 72 bytes"
    )
    String password

) {

    @Override
    public String toString() {
        return "LoginRequest[REDACTED]";
    }
}