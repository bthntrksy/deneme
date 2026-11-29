package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.HoursConfidence;
import com.tripoqus.entity.enums.ItineraryStopNodeType;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

/** Minutes since local midnight (1440 = end of day); not UTC timestamps. */
public record ItineraryStopResponse(
        UUID stopId,
        UUID placeId,
        int stopOrder,
        ItineraryStopNodeType nodeType,
        String name,
        Double latitude,
        Double longitude,
        int arrivalMinute,
        int departureMinute,
        int visitDurationMin,
        Integer timeWindowStartMinute,
        Integer timeWindowEndMinute,
        HoursConfidence hoursConfidence,
        boolean isSoftWindowRelaxed,
        int travelTimeFromPrevSec,
        int distanceFromPrevMeters,
        BigDecimal estimatedCostPerPerson,
        boolean isVisited,
        OffsetDateTime visitedAt
) {}
