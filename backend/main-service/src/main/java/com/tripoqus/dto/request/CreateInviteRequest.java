package com.tripoqus.dto.request;

import jakarta.validation.constraints.Min;

public record CreateInviteRequest(
    @Min(value = 1, message = "TTL hours must be at least 1")
    Integer ttlHours,

    @Min(value = 1, message = "Max uses must be at least 1")
    Integer maxUses
) {
}