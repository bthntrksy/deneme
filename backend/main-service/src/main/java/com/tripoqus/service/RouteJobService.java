package com.tripoqus.service;

import java.util.UUID;

/** Route job admission belongs to the route backend. */
public interface RouteJobService {
    /** Caller must already hold the group row write lock in a transaction.
     * Reject if PENDING/PROCESSING job exists (409).
     */
    void requireNoActiveJob(UUID groupId);

    /** Caller holds group row lock in the same transaction as vote APPROVED.
     * Reserve a PENDING VOTE_APPROVED job atomically and return its ID.
     * Implementation schedules dispatch only after successful commit.
     * Never calls Python inside the voting transaction.
     */
    UUID reserveApprovedVote(UUID groupId, UUID voteId, int expectedRouteVersion);
}
