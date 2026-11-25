
-- =============================================
-- V3: Create Group Management Tables
-- Project: Tripoqus
-- =============================================


-- =============================================
-- 3. GROUPS
-- =============================================

CREATE TABLE groups (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    name VARCHAR(150) NOT NULL,
    description TEXT,

    destination_name VARCHAR(255) NOT NULL,
    destination_center GEOGRAPHY(POINT, 4326) NOT NULL,

    accommodation_location GEOGRAPHY(POINT, 4326),
    accommodation_name VARCHAR(255),

    start_date DATE NOT NULL,
    end_date DATE NOT NULL,

    daily_start_time TIME NOT NULL DEFAULT '09:00:00',
    daily_end_time TIME NOT NULL DEFAULT '21:00:00',

    timezone VARCHAR(64) NOT NULL DEFAULT 'Europe/Istanbul',

    base_currency VARCHAR(10) NOT NULL DEFAULT 'TRY',

    max_members INTEGER NOT NULL DEFAULT 15,
    current_route_version INTEGER NOT NULL DEFAULT 0,

    created_by UUID NOT NULL,

    status VARCHAR(20) NOT NULL DEFAULT 'PLANNING',

    settled_at TIMESTAMPTZ,

    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_groups_created_by
        FOREIGN KEY (created_by)
        REFERENCES users(id),

    CONSTRAINT chk_groups_date_range
        CHECK (end_date >= start_date),

    CONSTRAINT chk_groups_daily_time_range
        CHECK (daily_end_time > daily_start_time),

    CONSTRAINT chk_groups_base_currency
        CHECK (base_currency IN ('TRY', 'EUR', 'USD')),

    CONSTRAINT chk_groups_max_members
        CHECK (max_members BETWEEN 2 AND 50),

    CONSTRAINT chk_groups_route_version
        CHECK (current_route_version >= 0),

    CONSTRAINT chk_groups_status
        CHECK (
            status IN (
                'PLANNING',
                'ACTIVE',
                'SETTLED',
                'ARCHIVED',
                'CLOSED'
            )
        )
);


-- =============================================
-- 4. GROUP MEMBERS
-- =============================================

CREATE TABLE group_members (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,
    user_id UUID NOT NULL,

    role VARCHAR(20) NOT NULL DEFAULT 'MEMBER',
    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    max_budget NUMERIC(12, 2),

    preferred_pace VARCHAR(20) NOT NULL DEFAULT 'MODERATE',

    preferred_transport VARCHAR(20) NOT NULL DEFAULT 'WALKING',

    joined_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    left_at TIMESTAMPTZ,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_group_members_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_group_members_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT uk_group_members_group_user
        UNIQUE (group_id, user_id),

    CONSTRAINT chk_group_members_role
        CHECK (role IN ('GROUP_ADMIN', 'MEMBER')),

    CONSTRAINT chk_group_members_status
        CHECK (status IN ('ACTIVE', 'LEFT', 'REMOVED')),

    CONSTRAINT chk_group_members_max_budget
        CHECK (max_budget >= 0),

    CONSTRAINT chk_group_members_preferred_pace
        CHECK (
            preferred_pace IN (
                'RELAXED',
                'MODERATE',
                'FAST_PACED'
            )
        ),

    CONSTRAINT chk_group_members_transport
        CHECK (
            preferred_transport IN (
                'WALKING',
                'PUBLIC_TRANSIT',
                'DRIVING'
            )
        )
);


-- =============================================
-- 5. USER PREFERENCES TAGS
-- =============================================

CREATE TABLE user_preferences_tags (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_member_id UUID NOT NULL,

    tag_name VARCHAR(64) NOT NULL,

    weight NUMERIC(3, 2) NOT NULL DEFAULT 1.00,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_user_preferences_tags_member
        FOREIGN KEY (group_member_id)
        REFERENCES group_members(id)
        ON DELETE CASCADE,

    CONSTRAINT uk_user_preferences_tags_member_tag
        UNIQUE (group_member_id, tag_name),

    CONSTRAINT chk_user_preferences_tags_weight
        CHECK (weight BETWEEN 0.10 AND 5.00)
);


-- =============================================
-- 6. GROUP INVITES
-- =============================================

CREATE TABLE group_invites (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,

    invite_code VARCHAR(32) NOT NULL UNIQUE,

    created_by UUID NOT NULL,

    max_uses INTEGER NOT NULL DEFAULT 15,
    used_count INTEGER NOT NULL DEFAULT 0,

    expires_at TIMESTAMPTZ NOT NULL,

    is_revoked BOOLEAN NOT NULL DEFAULT FALSE,
    revoked_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_group_invites_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_group_invites_created_by
        FOREIGN KEY (created_by)
        REFERENCES users(id),

    CONSTRAINT chk_group_invites_max_uses
        CHECK (max_uses > 0),

    CONSTRAINT chk_group_invites_used_count
        CHECK (
            used_count >= 0
            AND used_count <= max_uses
        ),

    CONSTRAINT chk_group_invites_expiration
        CHECK (expires_at > created_at)
);
