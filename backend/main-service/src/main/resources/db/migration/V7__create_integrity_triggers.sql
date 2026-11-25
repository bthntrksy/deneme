
-- =============================================
-- V7: Database Integrity Rules
-- Project: Tripoqus
-- =============================================


-- =============================================
-- 1. ROUTE INTEGRITY
-- =============================================

CREATE UNIQUE INDEX idx_one_active_route_job_per_group
    ON route_generation_jobs (group_id)
    WHERE status IN ('PENDING', 'PROCESSING');


CREATE UNIQUE INDEX idx_one_active_itinerary_per_group
    ON itineraries (group_id)
    WHERE status = 'ACTIVE';


-- =============================================
-- 2. IMMUTABLE FINANCIAL RECORDS
-- =============================================

CREATE FUNCTION prevent_financial_modification()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION
        'Operation % is not allowed on table %',
        TG_OP, TG_TABLE_NAME;
END;
$$;


CREATE TRIGGER trg_ledger_immutable
    BEFORE UPDATE OR DELETE OR TRUNCATE
    ON financial_ledger_entries
    FOR EACH STATEMENT
    EXECUTE FUNCTION prevent_financial_modification();


CREATE TRIGGER trg_settlement_prevent_delete
    BEFORE DELETE OR TRUNCATE
    ON settlement_payments
    FOR EACH STATEMENT
    EXECUTE FUNCTION prevent_financial_modification();


-- =============================================
-- 3. SETTLEMENT PAYMENT PROTECTION
-- =============================================

CREATE FUNCTION protect_settlement_payment()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF OLD.status <> 'PENDING' THEN
        RAISE EXCEPTION
            'Finalized settlement payments cannot be modified';
    END IF;

    IF NEW.id IS DISTINCT FROM OLD.id
        OR NEW.group_id IS DISTINCT FROM OLD.group_id
        OR NEW.from_user_id IS DISTINCT FROM OLD.from_user_id
        OR NEW.to_user_id IS DISTINCT FROM OLD.to_user_id
        OR NEW.amount IS DISTINCT FROM OLD.amount
        OR NEW.currency IS DISTINCT FROM OLD.currency
        OR NEW.idempotency_key IS DISTINCT FROM OLD.idempotency_key
        OR NEW.created_at IS DISTINCT FROM OLD.created_at
    THEN
        RAISE EXCEPTION
            'Settlement payment financial fields cannot be modified';
    END IF;

    RETURN NEW;
END;
$$;


CREATE TRIGGER trg_settlement_protect_update
    BEFORE UPDATE
    ON settlement_payments
    FOR EACH ROW
    EXECUTE FUNCTION protect_settlement_payment();


-- =============================================
-- 4. REVERSAL ENTRY VALIDATION
-- =============================================

CREATE FUNCTION validate_ledger_reversal()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    original_entry financial_ledger_entries%ROWTYPE;
BEGIN
    IF NEW.reversed_entry_id IS NULL THEN
        RETURN NEW;
    END IF;

    SELECT *
    INTO original_entry
    FROM financial_ledger_entries
    WHERE id = NEW.reversed_entry_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION
            'Original ledger entry does not exist';
    END IF;

    IF original_entry.reversed_entry_id IS NOT NULL THEN
        RAISE EXCEPTION
            'A reversal entry cannot be reversed';
    END IF;

    IF NEW.group_id IS DISTINCT FROM original_entry.group_id
        OR NEW.user_id IS DISTINCT FROM original_entry.user_id
        OR NEW.amount IS DISTINCT FROM original_entry.amount
        OR NEW.currency IS DISTINCT FROM original_entry.currency
    THEN
        RAISE EXCEPTION
            'Reversal entry must match the original ledger entry';
    END IF;

    IF NEW.direction = original_entry.direction THEN
        RAISE EXCEPTION
            'Reversal entry must have the opposite direction';
    END IF;

    IF NEW.source_expense_id
            IS DISTINCT FROM original_entry.source_expense_id
        OR NEW.source_split_id
            IS DISTINCT FROM original_entry.source_split_id
        OR NEW.source_payment_id
            IS DISTINCT FROM original_entry.source_payment_id
    THEN
        RAISE EXCEPTION
            'Reversal entry must match original source references';
    END IF;

    RETURN NEW;
END;
$$;


CREATE TRIGGER trg_validate_ledger_reversal
    BEFORE INSERT
    ON financial_ledger_entries
    FOR EACH ROW
    EXECUTE FUNCTION validate_ledger_reversal();


-- =============================================
-- 5. DEFAULT ACCOMMODATION LOCATION
-- =============================================

CREATE FUNCTION set_default_accommodation_location()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    IF NEW.accommodation_location IS NULL THEN
        NEW.accommodation_location := NEW.destination_center;
    END IF;

    RETURN NEW;
END;
$$;


CREATE TRIGGER trg_default_accommodation_location
    BEFORE INSERT OR UPDATE
    ON groups
    FOR EACH ROW
    EXECUTE FUNCTION set_default_accommodation_location();
