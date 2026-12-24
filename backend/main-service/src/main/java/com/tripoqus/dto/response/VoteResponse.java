package com.tripoqus.dto.response;

import com.tripoqus.entity.enums.VoteStatus;
import com.tripoqus.entity.enums.VoteType;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public record VoteResponse(
    UUID id,
    UUID groupId,
    UUID itineraryId,
    Integer baseRouteVersion,
    Integer dayNumber,
    VoteType voteType,
    UUID targetPlaceId,
    String targetPlaceName,
    UUID targetStopId,
    UUID initiatedByUserId,
    List<UUID> eligibleVoterIds,
    Integer totalEligibleVoters,
    Integer requiredMajorityCount,
    Integer approveCount,
    Integer rejectCount,
    VoteStatus status,
    OffsetDateTime expiresAt,
    Long remainingSeconds,
    OffsetDateTime resolvedAt,
    OffsetDateTime createdAt,
    UUID recalculationJobId,
    List<VoteBallotResponse> ballots
) {
}