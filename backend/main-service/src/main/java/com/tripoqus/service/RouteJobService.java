package com.tripoqus.service;

import java.util.UUID;

import com.tripoqus.dto.response.RouteJobAcceptedResponse;
import com.tripoqus.dto.response.RouteJobResponse;

public interface RouteJobService {

    RouteJobAcceptedResponse reserveInitial(
            UUID actorUserId,
            UUID groupId
    );

    RouteJobResponse getJob(
            UUID actorUserId,
            UUID groupId,
            UUID jobId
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