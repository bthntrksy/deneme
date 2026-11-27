package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.PreferredPace;
import com.tripoqus.entity.enums.TransportMode;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

public record GroupPreferenceSummaryResponse(
    UUID groupId,
    int activeMemberCount,
    BigDecimal minBudget,
    BigDecimal maxBudget,
    BigDecimal averageBudget,
    Map<String, BigDecimal> interestScores,
    PreferredPace preferredPace,
    TransportMode preferredTransport
) {
}