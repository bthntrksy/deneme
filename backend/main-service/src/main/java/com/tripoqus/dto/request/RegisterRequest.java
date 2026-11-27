package com.tripoqus.dto.request;

import com.tripoqus.validation.Utf8ByteLength;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(

    @NotBlank(message = "Full name is required")
    @Size(max = 150, message = "Full name is too long")
    String fullName,

    @NotBlank(message = "Email is required")
    @Email(message = "Email must be valid")
    @Size(max = 255, message = "Email is too long")
    String email,

    @NotBlank(message = "Password is required")
    @Size(min = 15, message = "Password must be at least 15 characters")
    @Utf8ByteLength(
        max = 72,
        message = "Password must not exceed 72 bytes"
    )
    String password

) {

    @Override
    public String toString() {
        return "RegisterRequest[REDACTED]";
    }
}