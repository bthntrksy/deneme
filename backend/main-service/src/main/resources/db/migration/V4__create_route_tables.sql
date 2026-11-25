-- =============================================
-- V4: Create Route Planning Tables
-- Project: Tripoqus
-- =============================================

-- =============================================
-- 7. PLACES
-- =============================================

CREATE TABLE places (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    osm_id VARCHAR(64) UNIQUE,

    name VARCHAR(255) NOT NULL,
    category VARCHAR(100) NOT NULL,

    osm_tags JSONB DEFAULT '{}'::jsonb,

    location GEOGRAPHY(POINT, 4326) NOT NULL,

    address TEXT,

    opening_time TIME,
    closing_time TIME,
    opening_hours_raw VARCHAR(255),

    hours_confidence VARCHAR(30)
        DEFAULT 'AI_ESTIMATED',

    default_visit_duration_min INTEGER NOT NULL
        DEFAULT 60,

    estimated_cost NUMERIC(10, 2) DEFAULT 0.00,

    currency VARCHAR(10) DEFAULT 'EUR',

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_places_hours_confidence
        CHECK (
            hours_confidence IN (
                'VERIFIED',
                'SOURCE_PROVIDED',
                'AI_ESTIMATED'
            )
        ),

    CONSTRAINT chk_places_visit_duration
        CHECK (default_visit_duration_min > 0),

    CONSTRAINT chk_places_estimated_cost
        CHECK (estimated_cost >= 0),

    CONSTRAINT chk_places_currency
        CHECK (currency IN ('TRY', 'EUR', 'USD'))
);

-- =============================================
-- 8. TEMP ROUTE CANDIDATES
-- =============================================

CREATE TABLE temp_route_candidates (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,
    place_id UUID NOT NULL,

    ai_priority_score NUMERIC(5, 2) NOT NULL
        DEFAULT 50.00,

    recommended_visit_duration_min INTEGER NOT NULL,

    estimated_cost_per_person NUMERIC(10, 2)
        NOT NULL DEFAULT 0.00,

    ideal_time_window_start TIME,
    ideal_time_window_end TIME,

    hours_confidence VARCHAR(30) NOT NULL,

    kmeans_cluster_day INTEGER,

    is_selected_in_route BOOLEAN NOT NULL
        DEFAULT FALSE,

    exclusion_reason TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_temp_route_candidates_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_temp_route_candidates_place
        FOREIGN KEY (place_id)
        REFERENCES places(id),

    CONSTRAINT uk_temp_route_candidates_group_place
        UNIQUE (group_id, place_id),

    CONSTRAINT chk_temp_candidates_priority
        CHECK (ai_priority_score BETWEEN 0 AND 100),

    CONSTRAINT chk_temp_candidates_visit_duration
        CHECK (recommended_visit_duration_min > 0),

    CONSTRAINT chk_temp_candidates_cost
        CHECK (estimated_cost_per_person >= 0),

    CONSTRAINT chk_temp_candidates_cluster_day
        CHECK (kmeans_cluster_day >= 1),

    CONSTRAINT chk_temp_candidates_hours_confidence
        CHECK (
            hours_confidence IN (
                'VERIFIED',
                'SOURCE_PROVIDED',
                'AI_ESTIMATED'
            )
        )
);

-- =============================================
-- 9. ROUTE GENERATION JOBS
-- =============================================

CREATE TABLE route_generation_jobs (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,
    triggered_by UUID,

    source_vote_id UUID,

    trigger_reason VARCHAR(50) NOT NULL
        DEFAULT 'INITIAL_GENERATE',

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

    relaxation_level_reached INTEGER DEFAULT 0,

    warnings JSONB DEFAULT '[]'::jsonb,

    error_message TEXT,

    result_route_version INTEGER,

    started_at TIMESTAMPTZ,
    completed_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_route_generation_jobs_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_route_generation_jobs_user
        FOREIGN KEY (triggered_by)
        REFERENCES users(id),

    CONSTRAINT chk_route_generation_jobs_status
        CHECK (
            status IN (
                'PENDING',
                'PROCESSING',
                'COMPLETED',
                'FAILED'
            )
        ),

    CONSTRAINT chk_route_generation_jobs_trigger
        CHECK (
            trigger_reason IN (
                'INITIAL_GENERATE',
                'VOTE_APPROVED'
            )
        ),

    CONSTRAINT chk_route_generation_jobs_relaxation
        CHECK (relaxation_level_reached BETWEEN 0 AND 3),

    CONSTRAINT chk_route_generation_jobs_version
        CHECK (result_route_version > 0),

    CONSTRAINT chk_route_generation_jobs_times
        CHECK (completed_at >= started_at)
);

-- =============================================
-- 10. ITINERARIES
-- =============================================

CREATE TABLE itineraries (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,

    route_version INTEGER NOT NULL,

    job_id UUID,

    changed_days INTEGER[] NOT NULL
        DEFAULT '{}'::integer[],

    transport_mode VARCHAR(20) NOT NULL
        DEFAULT 'WALKING',

    routing_provider VARCHAR(50) NOT NULL
        DEFAULT 'OPENROUTESERVICE',

    relaxation_stage_applied INTEGER NOT NULL
        DEFAULT 0,

    solver_metadata JSONB DEFAULT '{}'::jsonb,

    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMPTZ,

    generated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_itineraries_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_itineraries_job
        FOREIGN KEY (job_id)
        REFERENCES route_generation_jobs(id),

    CONSTRAINT uk_itineraries_group_route_version
        UNIQUE (group_id, route_version),

    CONSTRAINT chk_itineraries_route_version
        CHECK (route_version > 0),

    CONSTRAINT chk_itineraries_transport_mode
        CHECK (
            transport_mode IN (
                'WALKING',
                'PUBLIC_TRANSIT',
                'DRIVING'
            )
        ),

    CONSTRAINT chk_itineraries_relaxation_stage
        CHECK (relaxation_stage_applied BETWEEN 0 AND 3),

    CONSTRAINT chk_itineraries_status
        CHECK (
            status IN (
                'ACTIVE',
                'SUPERSEDED',
                'ARCHIVED'
            )
        )
);

-- =============================================
-- 11. ITINERARY DAYS
-- =============================================

CREATE TABLE itinerary_days (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    itinerary_id UUID NOT NULL,

    day_number INTEGER NOT NULL,

    plan_date DATE NOT NULL,

    cluster_centroid GEOGRAPHY(POINT, 4326),

    route_polyline GEOGRAPHY(LINESTRING, 4326),

    encoded_polyline TEXT,

    total_distance_meters INTEGER NOT NULL
        DEFAULT 0,

    total_travel_time_sec INTEGER NOT NULL
        DEFAULT 0,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_itinerary_days_itinerary
        FOREIGN KEY (itinerary_id)
        REFERENCES itineraries(id),

    CONSTRAINT uk_itinerary_days_itinerary_day_number
        UNIQUE (itinerary_id, day_number),

    CONSTRAINT chk_itinerary_days_day_number
        CHECK (day_number >= 1),

    CONSTRAINT chk_itinerary_days_distance
        CHECK (total_distance_meters >= 0),

    CONSTRAINT chk_itinerary_days_travel_time
        CHECK (total_travel_time_sec >= 0)
);

-- =============================================
-- 12. ITINERARY STOPS
-- =============================================

CREATE TABLE itinerary_stops (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    itinerary_day_id UUID NOT NULL,

    place_id UUID,

    stop_order INTEGER NOT NULL,

    node_type VARCHAR(30) NOT NULL
        DEFAULT 'ATTRACTION',

    planned_arrival_time TIME NOT NULL,
    planned_departure_time TIME NOT NULL,

    visit_duration_min INTEGER NOT NULL,

    time_window_start TIME,
    time_window_end TIME,

    hours_confidence VARCHAR(30) NOT NULL
        DEFAULT 'AI_ESTIMATED',

    is_soft_window_relaxed BOOLEAN NOT NULL
        DEFAULT FALSE,

    travel_time_from_prev_sec INTEGER NOT NULL
        DEFAULT 0,

    distance_from_prev_meters INTEGER NOT NULL
        DEFAULT 0,

    estimated_cost NUMERIC(10, 2) NOT NULL
        DEFAULT 0.00,

    is_visited BOOLEAN NOT NULL DEFAULT FALSE,
    visited_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_itinerary_stops_day
        FOREIGN KEY (itinerary_day_id)
        REFERENCES itinerary_days(id),

    CONSTRAINT fk_itinerary_stops_place
        FOREIGN KEY (place_id)
        REFERENCES places(id),

    CONSTRAINT uk_itinerary_stops_day_stop_order
        UNIQUE (itinerary_day_id, stop_order),

    CONSTRAINT chk_itinerary_stops_order
        CHECK (stop_order >= 0),

    CONSTRAINT chk_itinerary_stops_node_type
        CHECK (
            node_type IN (
                'START_ACCOMMODATION',
                'ATTRACTION',
                'MANDATORY_RESTAURANT',
                'TIME_WINDOW_BREAK',
                'END_ACCOMMODATION'
            )
        ),

    CONSTRAINT chk_itinerary_stops_planned_times
        CHECK (
            planned_departure_time >= planned_arrival_time
        ),

    CONSTRAINT chk_itinerary_stops_duration
        CHECK (visit_duration_min >= 0),

    CONSTRAINT chk_itinerary_stops_hours_confidence
        CHECK (
            hours_confidence IN (
                'VERIFIED',
                'SOURCE_PROVIDED',
                'AI_ESTIMATED'
            )
        ),

    CONSTRAINT chk_itinerary_stops_soft_relaxation
        CHECK (
            is_soft_window_relaxed = FALSE
            OR hours_confidence = 'AI_ESTIMATED'
        ),

    CONSTRAINT chk_itinerary_stops_travel_time
        CHECK (travel_time_from_prev_sec >= 0),

    CONSTRAINT chk_itinerary_stops_distance
        CHECK (distance_from_prev_meters >= 0),

    CONSTRAINT chk_itinerary_stops_cost
        CHECK (estimated_cost >= 0),

    CONSTRAINT chk_itinerary_stops_place_required
        CHECK (
            node_type NOT IN (
                'ATTRACTION',
                'MANDATORY_RESTAURANT'
            )
            OR place_id IS NOT NULL
        ),

    CONSTRAINT chk_itinerary_stops_break_place
        CHECK (
            node_type <> 'TIME_WINDOW_BREAK'
            OR place_id IS NULL
        ),

    CONSTRAINT chk_itinerary_stops_visited
        CHECK (
            (is_visited = TRUE AND visited_at IS NOT NULL)
            OR
            (is_visited = FALSE AND visited_at IS NULL)
        )
);