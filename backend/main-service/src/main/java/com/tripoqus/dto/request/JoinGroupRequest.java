package com.tripoqus.dto.request;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record JoinGroupRequest(
    @NotBlank(message = "Invite code is required")
    @Size(max = 32, message = "Invite code must be at most 32 characters")
    String inviteCode
) {
}