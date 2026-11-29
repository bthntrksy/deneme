package com.tripoqus.service;

import com.tripoqus.dto.internal.DiscoveryResult;
import com.tripoqus.dto.internal.RoutePlanningContext;
import com.tripoqus.dto.internal.RoutePlanningRequest;
import com.tripoqus.dto.response.GroupPreferenceSummaryResponse;
import com.tripoqus.entity.Group;

/** Kaan: pure mapping; no repositories, HTTP calls or route writes. */
public interface RoutePreferenceMapper {
    /** Called while the group and preference snapshot are available. */
    RoutePlanningContext prepare(Group group, GroupPreferenceSummaryResponse preferences);

    /** Preserve discovery place IDs, currency semantics and the context budget. */
    RoutePlanningRequest toRoutePlanningRequest(RoutePlanningContext context,
                                                DiscoveryResult discovery);
}
