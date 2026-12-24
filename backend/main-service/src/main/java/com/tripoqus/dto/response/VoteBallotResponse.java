package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.VoteChoice;

import java.time.OffsetDateTime;
import java.util.UUID;

public record VoteBallotResponse(
    UUID id,
    UUID userId,
    VoteChoice choice,
    OffsetDateTime castAt
) {
}