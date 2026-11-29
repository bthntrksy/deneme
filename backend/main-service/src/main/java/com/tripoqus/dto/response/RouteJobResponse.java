package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.RouteGenerationJobStatus;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record RouteJobResponse(
        UUID jobId,
        UUID groupId,
        UUID sourceVoteId,
        String triggerReason,
        RouteGenerationJobStatus status,
        Integer resultRouteVersion,
        Integer relaxationLevelReached,
        List<Warning> warnings,
        List<ExcludedPlace> excludedPlaces,
        String errorMessage,
        OffsetDateTime createdAt,
        OffsetDateTime startedAt,
        OffsetDateTime completedAt
) {
    // sourcePlaceId is the optimization/OSM identifier, NOT a public Place UUID.
    public record Warning(String code, Integer dayNumber, String message, String sourcePlaceId) {}
    public record ExcludedPlace(String sourcePlaceId, Integer dayNumber, String reasonCode, String reason) {}
}
