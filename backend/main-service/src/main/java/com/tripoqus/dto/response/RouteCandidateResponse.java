package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.HoursConfidence;
import java.math.BigDecimal;
import java.util.UUID;

public record RouteCandidateResponse(
        UUID candidateId,
        UUID placeId,
        String name,
        String category,
        double latitude,
        double longitude,
        BigDecimal aiPriorityScore,
        int recommendedVisitDurationMin,
        BigDecimal estimatedCostPerPerson,
        Currency currency,
        Integer idealTimeWindowStartMinute,
        Integer idealTimeWindowEndMinute,
        HoursConfidence hoursConfidence,
        Integer kmeansClusterDay,
        boolean isSelectedInRoute,
        String exclusionReason
) {}
