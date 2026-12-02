-- ============================================================================
-- V24__create_guest_ar_collections.sql
-- PMS Phase 2 - Step 3.4.3.13B.14B: Direct Guest AR Collections
-- ============================================================================

-- 1. Sequence for Direct Guest AR Collection Numbering
CREATE SEQUENCE IF NOT EXISTS guest_ar_collection_number_seq
    START WITH 10001
    INCREMENT BY 1;

-- 2. Expand API Idempotency Operation Constraint (preserving all V13-V23 values)
ALTER TABLE api_idempotency_keys DROP CONSTRAINT IF EXISTS chk_idempotency_operation;
ALTER TABLE api_idempotency_keys ADD CONSTRAINT chk_idempotency_operation
    CHECK (operation IN (
        'CREATE_GUEST',
        'CREATE_RESERVATION',
        'RECORD_ADVANCE_RECEIPT',
        'POST_EARNED_ROOM_CHARGE',
        'APPLY_ADVANCE_DEPOSIT',
        'REGISTER_PROPERTY_OWNER',
        'POST_OWNER_CAPITAL_CONTRIBUTION',
        'REGISTER_FINANCE_VENDOR',
        'RECORD_OPERATING_EXPENSE',
        'PAY_SUPPLIER_BILL',
        'APPROVE_FIXED_ASSET_POLICY',
        'REGISTER_FIXED_ASSET',
        'APPROVE_DEPRECIATION_POLICY',
        'POST_FIXED_ASSET_DEPRECIATION',
        'COLLECT_GUEST_AR'
    ));

-- 3. Expand Guest Folio Audit Action Constraint (preserving all V15-V18 values)
ALTER TABLE guest_folio_audit_events DROP CONSTRAINT IF EXISTS chk_folio_audit_action;
ALTER TABLE guest_folio_audit_events ADD CONSTRAINT chk_folio_audit_action
    CHECK (action_type IN (
        'FOLIO_CREATED',
        'FOLIO_STATUS_CHANGED',
        'FOLIO_LINE_CREATED',
        'FOLIO_LINE_UPDATED',
        'FOLIO_LINE_CANCELLED',
        'ADVANCE_RECEIPT_POSTED',
        'ROOM_CHARGE_POSTED',
        'DEPOSIT_APPLIED',
        'GUEST_AR_COLLECTED'
    ));

-- 4. Direct Guest AR Collections Table
CREATE TABLE guest_ar_collections (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    folio_id UUID NOT NULL,
    reservation_id UUID NOT NULL,
    guest_id UUID NOT NULL,
    collection_number VARCHAR(64) NOT NULL,
    payment_method VARCHAR(32) NOT NULL,
    payment_date DATE NOT NULL,
    amount NUMERIC(18, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    verification_mode VARCHAR(32) NOT NULL,
    debit_account_id UUID NOT NULL,
    credit_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    external_reference VARCHAR(128),
    verified_at TIMESTAMPTZ,
    verified_by VARCHAR(100),
    verification_notes VARCHAR(255),
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    collected_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,

    CONSTRAINT chk_guest_ar_collection_amount
        CHECK (amount > 0.00),
    CONSTRAINT chk_guest_ar_collection_currency
        CHECK (currency = 'INR'),
    CONSTRAINT chk_guest_ar_collection_method
        CHECK (payment_method IN ('CASH', 'UPI', 'BANK_TRANSFER')),
    CONSTRAINT chk_guest_ar_collection_status
        CHECK (status IN ('POSTED')),
    CONSTRAINT chk_guest_ar_collection_verification_mode
        CHECK (verification_mode IN ('PHYSICAL_CASH_ACKNOWLEDGED', 'MANUAL_STAFF_ATTESTATION')),
    CONSTRAINT chk_guest_ar_collection_verification
        CHECK (
            (payment_method = 'CASH' AND verification_mode = 'PHYSICAL_CASH_ACKNOWLEDGED')
            OR (
                payment_method IN ('UPI', 'BANK_TRANSFER')
                AND verification_mode = 'MANUAL_STAFF_ATTESTATION'
                AND external_reference IS NOT NULL
                AND BTRIM(external_reference) <> ''
                AND verified_at IS NOT NULL
                AND verified_by IS NOT NULL
                AND verification_notes IS NOT NULL
                AND BTRIM(verification_notes) <> ''
            )
        ),
    CONSTRAINT uq_guest_ar_collections_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_guest_ar_collections_property_number
        UNIQUE (property_id, collection_number),
    CONSTRAINT uq_guest_ar_collections_property_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT uq_guest_ar_collections_journal_entry
        UNIQUE (journal_entry_id),
    CONSTRAINT fk_guest_ar_collections_property
        FOREIGN KEY (property_id)
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_ar_collections_folio
        FOREIGN KEY (property_id, folio_id)
        REFERENCES guest_folios(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_ar_collections_folio_res_guest
        FOREIGN KEY (property_id, folio_id, reservation_id, guest_id)
        REFERENCES guest_folios(property_id, id, reservation_id, guest_id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_ar_collections_reservation
        FOREIGN KEY (property_id, reservation_id)
        REFERENCES reservations(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_ar_collections_guest
        FOREIGN KEY (guest_id)
        REFERENCES guests(id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_ar_collections_debit_account
        FOREIGN KEY (property_id, debit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_ar_collections_credit_account
        FOREIGN KEY (property_id, credit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_ar_collections_journal_entry
        FOREIGN KEY (property_id, journal_entry_id)
        REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT
);

CREATE INDEX idx_guest_ar_collections_folio
    ON guest_ar_collections(property_id, folio_id);
CREATE INDEX idx_guest_ar_collections_reservation
    ON guest_ar_collections(property_id, reservation_id);
CREATE INDEX idx_guest_ar_collections_collected_at
    ON guest_ar_collections(property_id, collected_at);
CREATE INDEX idx_guest_ar_collections_idempotency
    ON guest_ar_collections(property_id, idempotency_key);

CREATE UNIQUE INDEX uq_guest_ar_collections_electronic_ref
    ON guest_ar_collections (property_id, payment_method, LOWER(BTRIM(external_reference)))
    WHERE status = 'POSTED'
      AND payment_method IN ('UPI', 'BANK_TRANSFER')
      AND external_reference IS NOT NULL;

-- 5. Independent PostgreSQL Financial Integrity & Immutability Guard
CREATE OR REPLACE FUNCTION fn_enforce_guest_ar_collection_integrity()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_folio_status VARCHAR(32);
    v_property_tz VARCHAR(50);
    v_property_today DATE;
    v_locked_until DATE;
    v_expected_debit_code VARCHAR(20);
    v_debit_code VARCHAR(20);
    v_credit_code VARCHAR(20);
    v_line_count INTEGER;
    v_debit_match INTEGER;
    v_credit_match INTEGER;
    v_posted_earned NUMERIC(18, 2);
    v_deposit_applied NUMERIC(18, 2);
    v_other_collected NUMERIC(18, 2);
    v_available_ar NUMERIC(18, 2);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Guest AR collections cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Posted Guest AR collections are strictly immutable and cannot be updated.';
    END IF;

    -- Lock parent folio row to serialize concurrent AR settlements and deposit applications
    SELECT status INTO v_folio_status
    FROM guest_folios
    WHERE id = NEW.folio_id
      AND property_id = NEW.property_id
    FOR UPDATE;

    IF v_folio_status IS NULL THEN
        RAISE EXCEPTION 'Financial integrity violation: Guest folio % does not exist for property %.', NEW.folio_id, NEW.property_id;
    END IF;

    IF v_folio_status <> 'OPEN' THEN
        RAISE EXCEPTION 'Financial integrity violation: Guest AR collections require an OPEN folio (current status: %).', v_folio_status;
    END IF;

    -- Property timezone and future-date check
    SELECT COALESCE(NULLIF(BTRIM(timezone), ''), 'Asia/Kolkata') INTO v_property_tz
    FROM properties
    WHERE id = NEW.property_id;

    v_property_today := (CURRENT_TIMESTAMP AT TIME ZONE v_property_tz)::date;
    IF NEW.payment_date > v_property_today THEN
        RAISE EXCEPTION 'Financial integrity violation: Future-dated Guest AR collection (%) is not permitted on property date %.', NEW.payment_date, v_property_today;
    END IF;

    -- Books lock check
    SELECT books_locked_until_date INTO v_locked_until
    FROM property_financial_settings
    WHERE property_id = NEW.property_id;

    IF v_locked_until IS NOT NULL AND NEW.payment_date <= v_locked_until THEN
        RAISE EXCEPTION 'Financial integrity violation: Accounting date % is locked (books locked until %).', NEW.payment_date, v_locked_until;
    END IF;

    -- OPEN accounting period check
    IF NOT EXISTS (
        SELECT 1 FROM finance_accounting_periods
        WHERE property_id = NEW.property_id
          AND status = 'OPEN'
          AND NEW.payment_date >= start_date
          AND NEW.payment_date <= end_date
    ) THEN
        RAISE EXCEPTION 'Financial integrity violation: No OPEN accounting period covers payment_date % for property %.', NEW.payment_date, NEW.property_id;
    END IF;

    -- Verify debit and credit finance accounts belong to property and match 1010/1020 and 1100
    v_expected_debit_code := CASE WHEN NEW.payment_method = 'CASH' THEN '1010' ELSE '1020' END;

    SELECT account_code INTO v_debit_code
    FROM finance_accounts
    WHERE id = NEW.debit_account_id
      AND property_id = NEW.property_id
      AND is_active = TRUE
      AND is_allow_posting = TRUE;

    IF v_debit_code IS NULL OR v_debit_code <> v_expected_debit_code THEN
        RAISE EXCEPTION 'Financial integrity violation: Debit account % must be active posting account % for property %.', NEW.debit_account_id, v_expected_debit_code, NEW.property_id;
    END IF;

    SELECT account_code INTO v_credit_code
    FROM finance_accounts
    WHERE id = NEW.credit_account_id
      AND property_id = NEW.property_id
      AND is_active = TRUE
      AND is_allow_posting = TRUE;

    IF v_credit_code IS NULL OR v_credit_code <> '1100' THEN
        RAISE EXCEPTION 'Financial integrity violation: Credit account % must be active posting account 1100 for property %.', NEW.credit_account_id, NEW.property_id;
    END IF;

    -- Verify linked V7 journal entry is POSTED with exact source, amount, currency, and accounting_date
    IF NOT EXISTS (
        SELECT 1 FROM finance_journal_entries
        WHERE id = NEW.journal_entry_id
          AND property_id = NEW.property_id
          AND source_type = 'GUEST_AR_COLLECTION'
          AND source_id = NEW.id
          AND status = 'POSTED'
          AND total_amount = NEW.amount
          AND currency = NEW.currency
          AND accounting_date = NEW.payment_date
    ) THEN
        RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must belong to property %, have source_type GUEST_AR_COLLECTION, source_id %, status POSTED, total_amount %, currency %, and accounting_date %.',
            NEW.journal_entry_id, NEW.property_id, NEW.id, NEW.amount, NEW.currency, NEW.payment_date;
    END IF;

    -- Verify linked V7 journal has exactly 2 lines: Dr 1010/1020 and Cr 1100 for NEW.amount
    SELECT COUNT(*) INTO v_line_count
    FROM finance_journal_lines
    WHERE journal_entry_id = NEW.journal_entry_id
      AND property_id = NEW.property_id;

    SELECT COUNT(*) INTO v_debit_match
    FROM finance_journal_lines
    WHERE journal_entry_id = NEW.journal_entry_id
      AND property_id = NEW.property_id
      AND account_id = NEW.debit_account_id
      AND debit_amount = NEW.amount
      AND credit_amount = 0.00;

    SELECT COUNT(*) INTO v_credit_match
    FROM finance_journal_lines
    WHERE journal_entry_id = NEW.journal_entry_id
      AND property_id = NEW.property_id
      AND account_id = NEW.credit_account_id
      AND credit_amount = NEW.amount
      AND debit_amount = 0.00;

    IF v_line_count <> 2 OR v_debit_match <> 1 OR v_credit_match <> 1 THEN
        RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must contain exactly 2 lines (Dr % = %, Cr 1100 = %).',
            NEW.journal_entry_id, v_expected_debit_code, NEW.amount, NEW.amount;
    END IF;

    -- Verify available posted Guest AR is not exceeded
    SELECT COALESCE(SUM(amount), 0.00) INTO v_posted_earned
    FROM guest_earned_accommodation_charges
    WHERE folio_id = NEW.folio_id
      AND property_id = NEW.property_id
      AND status = 'POSTED';

    SELECT COALESCE(SUM(amount), 0.00) INTO v_deposit_applied
    FROM guest_deposit_applications
    WHERE folio_id = NEW.folio_id
      AND property_id = NEW.property_id
      AND status = 'POSTED';

    SELECT COALESCE(SUM(amount), 0.00) INTO v_other_collected
    FROM guest_ar_collections
    WHERE folio_id = NEW.folio_id
      AND property_id = NEW.property_id
      AND status = 'POSTED'
      AND id <> NEW.id;

    v_available_ar := v_posted_earned - v_deposit_applied - v_other_collected;
    IF NEW.amount > v_available_ar THEN
        RAISE EXCEPTION 'Financial integrity violation: Collection amount % exceeds available Guest AR % on folio %.',
            NEW.amount, v_available_ar, NEW.folio_id;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_guest_ar_collection_integrity ON guest_ar_collections;
CREATE TRIGGER trg_enforce_guest_ar_collection_integrity
BEFORE INSERT OR UPDATE OR DELETE ON guest_ar_collections
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_guest_ar_collection_integrity();

-- 6. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE guest_ar_collection_number_seq TO pms_app;
GRANT SELECT, INSERT ON guest_ar_collections TO pms_app;
