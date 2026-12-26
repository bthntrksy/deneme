package com.tripoqus.dto.response;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** Active vote is independent of the route version; changedDays covers all missed versions. */
public record RouteSyncResponse(
        boolean changed,
        int routeVersion,
        List<Integer> changedDays,
        ActiveVote activeVote,
        List<VisitedStop> visitedStops
) {
    /** Current-version visit snapshot, also returned if changed is false. */
    public record VisitedStop(
            UUID stopId,
            UUID placeId,
            int dayNumber,
            OffsetDateTime visitedAt
    ) {}

    public record ActiveVote(
            UUID voteId,
            int baseRouteVersion,
            int dayNumber,
            int totalEligibleVoters,
            int approveCount,
            int rejectCount,
            OffsetDateTime expiresAt
    ) {}
}
