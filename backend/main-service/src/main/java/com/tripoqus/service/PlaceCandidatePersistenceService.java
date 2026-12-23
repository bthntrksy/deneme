package com.tripoqus.service;

import java.util.Map;

import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;
import com.tripoqus.entity.Group;
import com.tripoqus.entity.Place;

public interface PlaceCandidatePersistenceService {

    Map<String, Place> persistCandidates(
            Group group,
            DiscoveryResult discovery,
            RoutePlanningRequest request,
            RoutePlanningResult result
    );
}