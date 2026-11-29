package com.tripoqus.dto.response;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ItineraryDayResponse(
        UUID itineraryDayId,
        int dayNumber,
        LocalDate planDate,
        String encodedPolyline,
        String polylineSource,
        String distanceSource,
        int totalDistanceMeters,
        int totalTravelTimeSec,
        BigDecimal estimatedCostPerPerson,
        List<ItineraryStopResponse> stops
) {}
