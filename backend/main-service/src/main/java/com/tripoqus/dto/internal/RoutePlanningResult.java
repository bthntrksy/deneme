package com.tripoqus.dto.internal;

import com.fasterxml.jackson.annotation.JsonProperty;

import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;

import java.math.BigDecimal;
import java.util.List;

public record RoutePlanningResult(

        List<DayItinerary> days,

        @JsonProperty("relaxation_level_reached")
        Integer relaxationLevelReached,

        @JsonProperty("unassigned_place_ids")
        List<String> unassignedPlaceIds,

        @JsonProperty("excluded_places")
        List<ExcludedPlace> excludedPlaces,

        List<RouteWarning> warnings

) {

    public enum DistanceSource {
        OPENROUTESERVICE,
        HAVERSINE
    }

    public enum PolylineSource {
        OPENROUTESERVICE,
        STRAIGHT_LINE
    }

    public enum WarningCode {
        SOFT_WINDOW_RELAXED,
        MEAL_REPLACED_BY_BREAK,
        MEAL_NOT_SCHEDULED
    }

    public enum ExclusionCode {
        OUTSIDE_OPENING_HOURS,
        INSUFFICIENT_TIME,
        NO_FEASIBLE_ROUTE,
        BUDGET_LIMIT
    }

    public record Coordinate(

            Double lat,
            Double lng

    ) {
    }

    public record DayItinerary(

            Integer day,

            @JsonProperty("relaxation_stage")
            Integer relaxationStage,

            @JsonProperty("total_travel_minutes")
            Integer totalTravelMinutes,

            @JsonProperty("total_distance_km")
            Double totalDistanceKm,

            @JsonProperty("distance_source")
            DistanceSource distanceSource,

            @JsonProperty("cluster_centroid")
            Coordinate clusterCentroid,

            @JsonProperty("encoded_polyline")
            String encodedPolyline,

            @JsonProperty("polyline_source")
            PolylineSource polylineSource,

            List<ScheduledStop> stops

    ) {
    }

    public record ScheduledStop(

            Integer order,

            @JsonProperty("place_id")
            String placeId,

            String name,

            @JsonProperty("node_type")
            ItineraryStopNodeType nodeType,

            Double lat,

            Double lng,

            @JsonProperty("arrival_minute")
            Integer arrivalMinute,

            @JsonProperty("departure_minute")
            Integer departureMinute,

            @JsonProperty("travel_minutes_from_prev")
            Integer travelMinutesFromPrev,

            @JsonProperty("distance_km_from_prev")
            Double distanceKmFromPrev,

            @JsonProperty("time_window_start_minute")
            Integer timeWindowStartMinute,

            @JsonProperty("time_window_end_minute")
            Integer timeWindowEndMinute,

            @JsonProperty("is_soft_window_relaxed")
            Boolean isSoftWindowRelaxed,

            @JsonProperty("is_visited")
            Boolean isVisited,

            @JsonProperty("hours_confidence")
            HoursConfidence hoursConfidence,

            @JsonProperty("estimated_cost")
            BigDecimal estimatedCost

    ) {
    }

    public record ExcludedPlace(

            @JsonProperty("place_id")
            String placeId,

            Integer day,

            @JsonProperty("reason_code")
            ExclusionCode reasonCode,

            String reason

    ) {
    }

    public record RouteWarning(

            WarningCode code,

            Integer day,

            String message,

            @JsonProperty("place_id")
            String placeId

    ) {
    }
}
