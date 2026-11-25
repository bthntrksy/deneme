
-- =============================================
-- V5: Create Voting System Tables
-- Project: Tripoqus
-- =============================================


-- =============================================
-- 13. VOTES
-- =============================================

CREATE TABLE votes (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,
    itinerary_id UUID NOT NULL,

    base_route_version INTEGER NOT NULL,
    day_number INTEGER NOT NULL,

    vote_type VARCHAR(20) NOT NULL,

    target_place_id UUID NOT NULL,
    target_stop_id UUID,

    initiated_by UUID NOT NULL,

    eligible_voter_ids UUID[] NOT NULL,

    total_eligible_voters INTEGER NOT NULL,

    required_majority_count INTEGER
        GENERATED ALWAYS AS (
            (total_eligible_voters / 2) + 1
        ) STORED,

    approve_count INTEGER NOT NULL DEFAULT 0,
    reject_count INTEGER NOT NULL DEFAULT 0,

    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    expires_at TIMESTAMPTZ NOT NULL,
    resolved_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_votes_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_votes_itinerary
        FOREIGN KEY (itinerary_id)
        REFERENCES itineraries(id),

    CONSTRAINT fk_votes_target_place
        FOREIGN KEY (target_place_id)
        REFERENCES places(id),

    CONSTRAINT fk_votes_target_stop
        FOREIGN KEY (target_stop_id)
        REFERENCES itinerary_stops(id),

    CONSTRAINT fk_votes_initiated_by
        FOREIGN KEY (initiated_by)
        REFERENCES users(id),

    CONSTRAINT chk_votes_route_version
        CHECK (base_route_version > 0),

    CONSTRAINT chk_votes_day_number
        CHECK (day_number >= 1),

    CONSTRAINT chk_votes_type
        CHECK (
            vote_type IN (
                'ADD_PLACE',
                'REMOVE_PLACE'
            )
        ),

    CONSTRAINT chk_votes_target_stop
        CHECK (
            (vote_type = 'REMOVE_PLACE'
                AND target_stop_id IS NOT NULL)
            OR
            (vote_type = 'ADD_PLACE'
                AND target_stop_id IS NULL)
        ),

    CONSTRAINT chk_votes_total_eligible_voters
        CHECK (total_eligible_voters > 0),

    CONSTRAINT chk_votes_snapshot_size
        CHECK (
            cardinality(eligible_voter_ids)
                = total_eligible_voters
        ),

    CONSTRAINT chk_votes_approve_count
        CHECK (approve_count >= 0),

    CONSTRAINT chk_votes_reject_count
        CHECK (reject_count >= 0),

    CONSTRAINT chk_votes_total_cast
        CHECK (
            approve_count + reject_count
                <= total_eligible_voters
        ),

    CONSTRAINT chk_votes_status
        CHECK (
            status IN (
                'ACTIVE',
                'APPROVED',
                'REJECTED',
                'EXPIRED'
            )
        ),

    CONSTRAINT chk_votes_expiration
        CHECK (expires_at > created_at),

    CONSTRAINT chk_votes_resolved_at
        CHECK (
            (status = 'ACTIVE' AND resolved_at IS NULL)
            OR
            (status <> 'ACTIVE' AND resolved_at IS NOT NULL)
        )
);


-- =============================================
-- 14. VOTE BALLOTS
-- =============================================

CREATE TABLE vote_ballots (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    vote_id UUID NOT NULL,
    user_id UUID NOT NULL,

    choice VARCHAR(20) NOT NULL,

    cast_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_vote_ballots_vote
        FOREIGN KEY (vote_id)
        REFERENCES votes(id),

    CONSTRAINT fk_vote_ballots_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT uk_vote_ballots_vote_user
        UNIQUE (vote_id, user_id),

    CONSTRAINT chk_vote_ballots_choice
        CHECK (
            choice IN (
                'APPROVE',
                'REJECT'
            )
        )
);


-- =============================================
-- ONE ACTIVE VOTE PER GROUP
-- =============================================

CREATE UNIQUE INDEX idx_one_active_vote_per_group
    ON votes (group_id)
    WHERE status = 'ACTIVE';


-- =============================================
-- ROUTE GENERATION JOB -> VOTE FOREIGN KEY
-- =============================================

ALTER TABLE route_generation_jobs
    ADD CONSTRAINT fk_route_generation_jobs_source_vote
    FOREIGN KEY (source_vote_id)
    REFERENCES votes(id);
