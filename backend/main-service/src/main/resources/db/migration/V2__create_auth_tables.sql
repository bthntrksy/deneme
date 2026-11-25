
-- =============================================
-- V2: Create Authentication Tables
-- Project: Tripoqus
-- =============================================


-- =============================================
-- 1. USERS
-- =============================================

CREATE TABLE users (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    email VARCHAR(255) UNIQUE,
    password_hash VARCHAR(255),

    full_name VARCHAR(150) NOT NULL,

    phone_number VARCHAR(30),
    avatar_url TEXT,
    expo_push_token VARCHAR(255),

    status VARCHAR(30) NOT NULL DEFAULT 'ACTIVE',

    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMPTZ,
    pseudonymized_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT chk_users_status
        CHECK (
            status IN (
                'ACTIVE',
                'SUSPENDED',
                'DELETED_PSEUDONYMIZED'
            )
        ),

    CONSTRAINT chk_users_active_credentials
        CHECK (
            status <> 'ACTIVE'
            OR (
                email IS NOT NULL
                AND password_hash IS NOT NULL
            )
        )
);


-- =============================================
-- 2. REFRESH TOKENS
-- =============================================

CREATE TABLE refresh_tokens (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    user_id UUID NOT NULL,

    token_hash VARCHAR(255) NOT NULL UNIQUE,

    family_id UUID NOT NULL,

    device_info VARCHAR(255),
    ip_address INET,

    is_revoked BOOLEAN NOT NULL DEFAULT FALSE,
    revoked_at TIMESTAMPTZ,

    replaced_by_token_id UUID,

    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_refresh_tokens_user
        FOREIGN KEY (user_id)
        REFERENCES users(id)
        ON DELETE CASCADE,

    CONSTRAINT fk_refresh_tokens_replaced_by
        FOREIGN KEY (replaced_by_token_id)
        REFERENCES refresh_tokens(id)
);
