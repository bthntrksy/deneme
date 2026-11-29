package com.tripoqus.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record UpdateUserRequest(

        @NotBlank(message = "Full name is required")
        @Size(max = 150, message = "Full name is too long")
        String fullName,

        @Size(max = 30, message = "Phone number is too long")
        String phoneNumber,

        @Size(max = 2048, message = "Avatar URL is too long")
        String avatarUrl

) {
}