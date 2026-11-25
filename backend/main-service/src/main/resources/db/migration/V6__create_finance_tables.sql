
-- =============================================
-- V6: Create Finance Tables
-- Project: Tripoqus
-- =============================================


-- =============================================
-- 15. EXPENSES
-- =============================================

CREATE TABLE expenses (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,
    paid_by_user_id UUID NOT NULL,
    created_by_user_id UUID NOT NULL,

    title VARCHAR(200) NOT NULL,
    description TEXT,

    category VARCHAR(30) NOT NULL DEFAULT 'OTHER',

    total_amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL,

    split_method VARCHAR(20) NOT NULL DEFAULT 'EQUAL',

    expense_date TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE',

    cancelled_at TIMESTAMPTZ,
    cancelled_by_user_id UUID,
    cancellation_reason TEXT,

    has_settled_payment_lock BOOLEAN NOT NULL
        DEFAULT FALSE,

    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_expenses_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_expenses_paid_by
        FOREIGN KEY (paid_by_user_id)
        REFERENCES users(id),

    CONSTRAINT fk_expenses_created_by
        FOREIGN KEY (created_by_user_id)
        REFERENCES users(id),

    CONSTRAINT fk_expenses_cancelled_by
        FOREIGN KEY (cancelled_by_user_id)
        REFERENCES users(id),

    CONSTRAINT chk_expenses_total_amount
        CHECK (
            total_amount > 0
            AND total_amount <> 'NaN'::numeric
        ),

    CONSTRAINT chk_expenses_currency
        CHECK (currency IN ('TRY', 'EUR', 'USD')),

    CONSTRAINT chk_expenses_category
        CHECK (
            category IN (
                'ACCOMMODATION',
                'FOOD_DRINK',
                'TRANSPORT',
                'TICKETS_ACTIVITIES',
                'SHOPPING',
                'OTHER'
            )
        ),

    CONSTRAINT chk_expenses_split_method
        CHECK (
            split_method IN (
                'EQUAL',
                'EXACT_AMOUNT',
                'PERCENTAGE',
                'SHARES'
            )
        ),

    CONSTRAINT chk_expenses_status
        CHECK (status IN ('ACTIVE', 'CANCELLED')),

    CONSTRAINT chk_expenses_cancellation
        CHECK (
            (
                status = 'ACTIVE'
                AND cancelled_at IS NULL
                AND cancelled_by_user_id IS NULL
            )
            OR
            (
                status = 'CANCELLED'
                AND cancelled_at IS NOT NULL
                AND cancelled_by_user_id IS NOT NULL
            )
        )
);


-- =============================================
-- 16. EXPENSE SPLITS
-- =============================================

CREATE TABLE expense_splits (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    expense_id UUID NOT NULL,
    user_id UUID NOT NULL,

    share_amount NUMERIC(12, 2) NOT NULL,

    share_percentage NUMERIC(5, 2),
    share_units INTEGER,

    is_active BOOLEAN NOT NULL DEFAULT TRUE,

    is_deleted BOOLEAN NOT NULL DEFAULT FALSE,
    deleted_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_expense_splits_expense
        FOREIGN KEY (expense_id)
        REFERENCES expenses(id),

    CONSTRAINT fk_expense_splits_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT uk_expense_splits_expense_user
        UNIQUE (expense_id, user_id),

    CONSTRAINT chk_expense_splits_amount
        CHECK (
            share_amount >= 0
            AND share_amount <> 'NaN'::numeric
        ),

    CONSTRAINT chk_expense_splits_percentage
        CHECK (
            share_percentage BETWEEN 0 AND 100
        ),

    CONSTRAINT chk_expense_splits_units
        CHECK (share_units > 0)
);


-- =============================================
-- 17. RECEIPT FILES
-- =============================================

CREATE TABLE receipt_files (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    expense_id UUID NOT NULL UNIQUE,
    uploaded_by UUID NOT NULL,

    storage_key VARCHAR(512) NOT NULL UNIQUE,

    original_filename VARCHAR(255) NOT NULL,

    mime_type VARCHAR(100) NOT NULL,

    file_size_bytes INTEGER NOT NULL,

    sha256_checksum VARCHAR(64) NOT NULL,

    purge_scheduled_at TIMESTAMPTZ,

    is_purged_from_disk BOOLEAN NOT NULL
        DEFAULT FALSE,

    purged_at TIMESTAMPTZ,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_receipt_files_expense
        FOREIGN KEY (expense_id)
        REFERENCES expenses(id),

    CONSTRAINT fk_receipt_files_uploaded_by
        FOREIGN KEY (uploaded_by)
        REFERENCES users(id),

    CONSTRAINT chk_receipt_files_size
        CHECK (
            file_size_bytes BETWEEN 1 AND 5242880
        ),

    CONSTRAINT chk_receipt_files_mime_type
        CHECK (
            mime_type IN (
                'image/jpeg',
                'image/png',
                'image/webp',
                'application/pdf'
            )
        ),

    CONSTRAINT chk_receipt_files_checksum
        CHECK (
            sha256_checksum ~ '^[0-9a-fA-F]{64}$'
        ),

    CONSTRAINT chk_receipt_files_purged
        CHECK (
            (
                is_purged_from_disk = FALSE
                AND purged_at IS NULL
            )
            OR
            (
                is_purged_from_disk = TRUE
                AND purged_at IS NOT NULL
            )
        )
);


-- =============================================
-- 18. SETTLEMENT PAYMENTS
-- =============================================

CREATE TABLE settlement_payments (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,

    from_user_id UUID NOT NULL,
    to_user_id UUID NOT NULL,

    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL,

    idempotency_key VARCHAR(128) NOT NULL UNIQUE,

    status VARCHAR(20) NOT NULL DEFAULT 'PENDING',

    note TEXT,

    confirmed_at TIMESTAMPTZ,

    rejected_at TIMESTAMPTZ,
    rejection_reason TEXT,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_settlement_payments_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_settlement_payments_from_user
        FOREIGN KEY (from_user_id)
        REFERENCES users(id),

    CONSTRAINT fk_settlement_payments_to_user
        FOREIGN KEY (to_user_id)
        REFERENCES users(id),

    CONSTRAINT chk_settlement_payments_different_users
        CHECK (from_user_id <> to_user_id),

    CONSTRAINT chk_settlement_payments_amount
        CHECK (
            amount > 0
            AND amount <> 'NaN'::numeric
        ),

    CONSTRAINT chk_settlement_payments_currency
        CHECK (currency IN ('TRY', 'EUR', 'USD')),

    CONSTRAINT chk_settlement_payments_status
        CHECK (
            status IN (
                'PENDING',
                'CONFIRMED',
                'REJECTED'
            )
        ),

    CONSTRAINT chk_settlement_payments_status_dates
        CHECK (
            (
                status = 'PENDING'
                AND confirmed_at IS NULL
                AND rejected_at IS NULL
            )
            OR
            (
                status = 'CONFIRMED'
                AND confirmed_at IS NOT NULL
                AND rejected_at IS NULL
            )
            OR
            (
                status = 'REJECTED'
                AND confirmed_at IS NULL
                AND rejected_at IS NOT NULL
            )
        )
);


-- =============================================
-- 19. FINANCIAL LEDGER ENTRIES
-- =============================================

CREATE TABLE financial_ledger_entries (

    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),

    group_id UUID NOT NULL,
    user_id UUID NOT NULL,

    entry_type VARCHAR(30) NOT NULL,

    direction CHAR(6) NOT NULL,

    amount NUMERIC(12, 2) NOT NULL,
    currency VARCHAR(10) NOT NULL,

    source_expense_id UUID,
    source_split_id UUID,
    source_payment_id UUID,

    reversed_entry_id UUID UNIQUE,

    description TEXT NOT NULL,

    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),

    CONSTRAINT fk_ledger_entries_group
        FOREIGN KEY (group_id)
        REFERENCES groups(id),

    CONSTRAINT fk_ledger_entries_user
        FOREIGN KEY (user_id)
        REFERENCES users(id),

    CONSTRAINT fk_ledger_entries_expense
        FOREIGN KEY (source_expense_id)
        REFERENCES expenses(id),

    CONSTRAINT fk_ledger_entries_split
        FOREIGN KEY (source_split_id)
        REFERENCES expense_splits(id),

    CONSTRAINT fk_ledger_entries_payment
        FOREIGN KEY (source_payment_id)
        REFERENCES settlement_payments(id),

    CONSTRAINT fk_ledger_entries_reversed
        FOREIGN KEY (reversed_entry_id)
        REFERENCES financial_ledger_entries(id),

    CONSTRAINT uk_financial_ledger_entries_split_type
        UNIQUE (source_split_id, entry_type),

    CONSTRAINT uk_financial_ledger_entries_payment_type
        UNIQUE (source_payment_id, entry_type),

    CONSTRAINT chk_ledger_entries_amount
        CHECK (
            amount > 0
            AND amount <> 'NaN'::numeric
        ),

    CONSTRAINT chk_ledger_entries_currency
        CHECK (currency IN ('TRY', 'EUR', 'USD')),

    CONSTRAINT chk_ledger_entries_direction
        CHECK (direction IN ('CREDIT', 'DEBIT')),

    CONSTRAINT chk_ledger_entries_type
        CHECK (
            entry_type IN (
                'EXPENSE_PAID',
                'EXPENSE_SPLIT_DEBT',
                'SETTLEMENT_SENT',
                'SETTLEMENT_RECEIVED',
                'REVERSAL_CREDIT',
                'REVERSAL_DEBIT'
            )
        ),

    CONSTRAINT chk_ledger_entries_type_direction
        CHECK (
            (
                entry_type IN (
                    'EXPENSE_PAID',
                    'SETTLEMENT_SENT',
                    'REVERSAL_CREDIT'
                )
                AND direction = 'CREDIT'
            )
            OR
            (
                entry_type IN (
                    'EXPENSE_SPLIT_DEBT',
                    'SETTLEMENT_RECEIVED',
                    'REVERSAL_DEBIT'
                )
                AND direction = 'DEBIT'
            )
        ),

    CONSTRAINT chk_ledger_entries_reversal
        CHECK (
            (
                entry_type IN (
                    'REVERSAL_CREDIT',
                    'REVERSAL_DEBIT'
                )
                AND reversed_entry_id IS NOT NULL
            )
            OR
            (
                entry_type NOT IN (
                    'REVERSAL_CREDIT',
                    'REVERSAL_DEBIT'
                )
                AND reversed_entry_id IS NULL
            )
        ),

    CONSTRAINT chk_ledger_entries_no_self_reversal
        CHECK (reversed_entry_id <> id),

    CONSTRAINT chk_ledger_entries_source
        CHECK (
            (
                entry_type = 'EXPENSE_PAID'
                AND source_expense_id IS NOT NULL
                AND source_split_id IS NULL
                AND source_payment_id IS NULL
            )
            OR
            (
                entry_type = 'EXPENSE_SPLIT_DEBT'
                AND source_expense_id IS NOT NULL
                AND source_split_id IS NOT NULL
                AND source_payment_id IS NULL
            )
            OR
            (
                entry_type IN (
                    'SETTLEMENT_SENT',
                    'SETTLEMENT_RECEIVED'
                )
                AND source_payment_id IS NOT NULL
                AND source_expense_id IS NULL
                AND source_split_id IS NULL
            )
            OR
            (
                entry_type IN (
                    'REVERSAL_CREDIT',
                    'REVERSAL_DEBIT'
                )
                AND reversed_entry_id IS NOT NULL
            )
        )
);


-- Prevent duplicate expense credit entries

CREATE UNIQUE INDEX idx_ledger_one_expense_paid
    ON financial_ledger_entries (source_expense_id)
    WHERE entry_type = 'EXPENSE_PAID';
