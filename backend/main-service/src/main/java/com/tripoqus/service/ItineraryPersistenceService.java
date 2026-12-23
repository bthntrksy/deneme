package com.tripoqus.service;

import com.tripoqus.dto.internal.ClaimedRouteJob;
import com.tripoqus.dto.internal.DayRecalculationOutcome;
import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.InitialRouteSnapshot;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.internal.RoutePlanningResult;

public interface ItineraryPersistenceService {

    void publishInitial(
            ClaimedRouteJob job,
            InitialRouteSnapshot snapshot,
            DiscoveryResult discovery,
            RoutePlanningRequest request,
            RoutePlanningResult result
    );

    void publishRecalculatedDay(
            ClaimedRouteJob job,
            DayRecalculationOutcome outcome
    );
}