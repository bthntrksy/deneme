package com.tripoqus.dto.request;

import com.tripoqus.entity.enums.VoteChoice;
import jakarta.validation.constraints.NotNull;

public record CastVoteRequest(
    @NotNull(message = "Vote choice is required")
    VoteChoice choice
) {
}