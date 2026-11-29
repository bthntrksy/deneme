package com.tripoqus.dto.internal;

/** Calculation only. The worker/persistence service owns all route writes. */
public record DayRecalculationOutcome(
        DayRecalculationRequest request,
        RoutePlanningResult result
) {}
