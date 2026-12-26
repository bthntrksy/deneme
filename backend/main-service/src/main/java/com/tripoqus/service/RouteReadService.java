package com.tripoqus.service;

import com.tripoqus.dto.response.ItineraryResponse;
import com.tripoqus.dto.response.ItineraryDayResponse;
import com.tripoqus.dto.response.RouteCandidateResponse;
import com.tripoqus.dto.response.RouteSyncResponse;

import java.util.List;
import java.util.UUID;

public interface RouteReadService {
    ItineraryResponse getCurrentRoute(UUID actorUserId, UUID groupId);
    ItineraryDayResponse getDay(UUID actorUserId, UUID groupId, int dayNumber);
    List<RouteCandidateResponse> getCandidates(UUID actorUserId, UUID groupId);
    RouteSyncResponse sync(UUID actorUserId, UUID groupId, int sinceVersion);
}
