package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.Currency;
import com.tripoqus.entity.enums.TransportMode;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record ItineraryResponse(
        UUID groupId,
        UUID itineraryId,
        int routeVersion,
        OffsetDateTime generatedAt,
        boolean stale,
        String timezone,
        Currency currency,
        TransportMode transportMode,
        BigDecimal maxBudgetPerPerson,
        BigDecimal estimatedCostPerPerson,
        int relaxationStageApplied,
        List<Integer> changedDays,
        List<ItineraryDayResponse> days
) {}
