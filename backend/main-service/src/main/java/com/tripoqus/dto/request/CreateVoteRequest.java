package com.tripoqus.dto.request;

import com.tripoqus.entity.enums.VoteType;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public record CreateVoteRequest(
    @NotNull(message = "Base route version is required")
    @Min(value = 1, message = "Base route version must be at least 1")
    Integer baseRouteVersion,

    @NotNull(message = "Day number is required")
    @Min(value = 1, message = "Day number must be at least 1")
    Integer dayNumber,

    @NotNull(message = "Vote type is required")
    VoteType voteType,

    @NotNull(message = "Target place ID is required")
    UUID targetPlaceId,

    UUID targetStopId
) {
}