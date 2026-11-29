package com.tripoqus.dto.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;

import java.math.BigDecimal;
import java.util.List;

public record DayRecalculationRequest(
        @JsonProperty("day_number") int dayNumber,
        @JsonProperty("day_start_minute") int dayStartMinute,
        @JsonProperty("day_end_minute") int dayEndMinute,
        @JsonProperty("current_minute") Integer currentMinute,
        @JsonProperty("transport_mode") String transportMode,
        RoutePlanningRequest.Accommodation accommodation,
        @JsonProperty("meal_windows") List<RoutePlanningRequest.MealWindow> mealWindows,
        @JsonProperty("visited_stops") List<VisitedStop> visitedStops,
        List<RoutePlanningRequest.PlaceNode> places,
        @JsonProperty("max_budget_per_person")
        @JsonInclude(JsonInclude.Include.NON_NULL) BigDecimal maxBudgetPerPerson
) {
    public DayRecalculationRequest(int dayNumber, int dayStartMinute, int dayEndMinute,
                                  Integer currentMinute, String transportMode,
                                  RoutePlanningRequest.Accommodation accommodation,
                                  List<RoutePlanningRequest.MealWindow> mealWindows,
                                  List<VisitedStop> visitedStops,
                                  List<RoutePlanningRequest.PlaceNode> places) {
        this(dayNumber, dayStartMinute, dayEndMinute, currentMinute, transportMode,
                accommodation, mealWindows, visitedStops, places, null);
    }

    public record VisitedStop(
            @JsonProperty("place_id") String placeId,
            String name,
            @JsonProperty("node_type") ItineraryStopNodeType nodeType,
            Double lat,
            Double lng,
            @JsonProperty("arrival_minute") int arrivalMinute,
            @JsonProperty("departure_minute") int departureMinute,
            @JsonProperty("travel_minutes_from_prev") int travelMinutesFromPrev,
            @JsonProperty("distance_km_from_prev") double distanceKmFromPrev,
            @JsonProperty("hours_confidence") HoursConfidence hoursConfidence,
            @JsonProperty("estimated_cost") BigDecimal estimatedCost
    ) {}
}
