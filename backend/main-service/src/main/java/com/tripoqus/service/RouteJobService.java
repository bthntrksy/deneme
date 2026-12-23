package com.tripoqus.service;

import java.util.UUID;

import com.tripoqus.dto.response.RouteJobAcceptedResponse;

public interface RouteJobService {

    RouteJobAcceptedResponse reserveInitial(
            UUID actorUserId,
            UUID groupId
    );

    void requireNoActiveJob(UUID groupId);

    UUID reserveApprovedVote(
            UUID groupId,
            UUID voteId,
            int expectedRouteVersion
    );

    record JobReserved(UUID jobId) {
    }
}