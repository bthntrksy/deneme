package com.tripoqus.dto.internal;

import java.time.LocalDate;

public record InitialRouteSnapshot(
        LocalDate startDate,
        LocalDate endDate,
        String timezone,
        RoutePlanningContext context
) {
}