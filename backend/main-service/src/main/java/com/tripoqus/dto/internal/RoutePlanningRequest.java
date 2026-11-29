package com.tripoqus.dto.internal;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonInclude;

import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;

import java.math.BigDecimal;
import java.util.List;

public record RoutePlanningRequest(

        int days,

        @JsonProperty("day_start_minute")
        int dayStartMinute,

        @JsonProperty("day_end_minute")
        int dayEndMinute,

        @JsonProperty("transport_mode")
        String transportMode,

        Accommodation accommodation,

        List<PlaceNode> places,

        @JsonProperty("meal_windows")
        List<MealWindow> mealWindows,

        @JsonProperty("max_budget_per_person")
        @JsonInclude(JsonInclude.Include.NON_NULL)
        BigDecimal maxBudgetPerPerson

) {
    public RoutePlanningRequest(int days, int dayStartMinute, int dayEndMinute,
                                String transportMode, Accommodation accommodation,
                                List<PlaceNode> places, List<MealWindow> mealWindows) {
        this(days, dayStartMinute, dayEndMinute, transportMode, accommodation,
                places, mealWindows, null);
    }


    public record Accommodation(

            String name,
            double lat,
            double lng

    ) {
    }

    public record PlaceNode(

            @JsonProperty("place_id")
            String placeId,

            String name,

            double lat,

            double lng,

            @JsonProperty("node_type")
            ItineraryStopNodeType nodeType,

            @JsonProperty("visit_duration_minutes")
            int visitDurationMinutes,

            @JsonProperty("open_minute")
            int openMinute,

            @JsonProperty("close_minute")
            int closeMinute,

            int priority,

            @JsonProperty("hours_confidence")
            HoursConfidence hoursConfidence,

            @JsonProperty("estimated_cost")
            BigDecimal estimatedCost

    ) {
    }

    public record MealWindow(

            String name,

            @JsonProperty("start_minute")
            int startMinute,

            @JsonProperty("end_minute")
            int endMinute,

            @JsonProperty("duration_minutes")
            int durationMinutes

    ) {
    }
}
