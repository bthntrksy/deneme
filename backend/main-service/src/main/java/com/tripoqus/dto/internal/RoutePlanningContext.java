package com.tripoqus.dto.internal;

import com.tripoqus.entity.enums.PreferredPace;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/** Immutable planning snapshot; all money is per person in discovery.currency(). */
public record RoutePlanningContext(
        UUID groupId,
        int days,
        int dayStartMinute,
        int dayEndMinute,
        String transportMode,
        RoutePlanningRequest.Accommodation accommodation,
        List<RoutePlanningRequest.MealWindow> mealWindows,
        BigDecimal maxBudgetPerPerson,
        DiscoveryRequest discoveryRequest,
        PreferredPace preferredPace
) {
    public RoutePlanningContext {
        mealWindows = List.copyOf(mealWindows);
        discoveryRequest = new DiscoveryRequest(
                discoveryRequest.city(), discoveryRequest.lat(), discoveryRequest.lng(),
                discoveryRequest.currency(), discoveryRequest.radiusMeters(),
                List.copyOf(discoveryRequest.interests()),
                List.copyOf(discoveryRequest.dietaryPreferences()),
                discoveryRequest.budgetLevel(), discoveryRequest.maxResults());
    }
}
