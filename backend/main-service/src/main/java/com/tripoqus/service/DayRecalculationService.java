package com.tripoqus.service;

import com.tripoqus.dto.internal.DayRecalculationOutcome;
import java.util.UUID;

/** Batu: invoked by the shared async worker after the approval commit. */
public interface DayRecalculationService {
    /** Read an immutable snapshot in a short transaction, release it, then call
     * OptimizationEngineClient.recalculateDay. No writes to jobs, votes or routes.
     * Reject stale version, invalid target, or a result not applying the approved change.
     */
    DayRecalculationOutcome recalculate(UUID groupId, UUID voteId, int expectedRouteVersion);
}
