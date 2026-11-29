package com.tripoqus.service;

import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;

/** Batu: read-only vote summary used by Route Sync after membership authorization. */
public interface ActiveVoteQuery {
    Optional<Summary> findActive(UUID groupId);

    record Summary(UUID voteId, int baseRouteVersion, int dayNumber,
                   int totalEligibleVoters, int approveCount, int rejectCount,
                   OffsetDateTime expiresAt) {}
}
