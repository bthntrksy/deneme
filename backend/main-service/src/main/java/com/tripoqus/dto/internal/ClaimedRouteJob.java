package com.tripoqus.dto.internal;

import java.util.UUID;

public record ClaimedRouteJob(
        UUID jobId,
        UUID groupId,
        UUID sourceVoteId,
        int expectedRouteVersion
) {
}