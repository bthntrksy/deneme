package com.tripoqus.dto.response;

import java.util.UUID;

public record UserResponse(

        UUID id,
        String email,
        String fullName,
        String phoneNumber,
        String avatarUrl

) {
}