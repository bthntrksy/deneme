package com.tripoqus.service;

import java.util.UUID;

public interface RouteVisitService {

    void markVisited(
            UUID actorUserId,
            UUID groupId,
            UUID stopId,
            int baseRouteVersion
    );
}