-- ============================================================================
-- V19__create_owner_capital_contributions.sql
-- PMS Phase 2 - Step 3.4.3.13B.7B: Property-Scoped Owner Capital Contributions
-- ============================================================================

-- 1. Sequence for Owner Capital Contribution Numbering
CREATE SEQUENCE IF NOT EXISTS owner_capital_contribution_number_seq
    START WITH 10001
    INCREMENT BY 1;

-- 2. Expand API Idempotency Operation Constraint (preserving all V13-V18 values)
ALTER TABLE api_idempotency_keys DROP CONSTRAINT IF EXISTS chk_idempotency_operation;
ALTER TABLE api_idempotency_keys ADD CONSTRAINT chk_idempotency_operation
    CHECK (operation IN (
        'CREATE_GUEST',
        'CREATE_RESERVATION',
        'RECORD_ADVANCE_RECEIPT',
        'POST_EARNED_ROOM_CHARGE',
        'APPLY_ADVANCE_DEPOSIT',
        'REGISTER_PROPERTY_OWNER',
        'POST_OWNER_CAPITAL_CONTRIBUTION'
    ));

-- 3. Property-Scoped Owner Registry
CREATE TABLE property_owners (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    owner_name VARCHAR(150) NOT NULL,
    contact_email VARCHAR(150),
    contact_phone VARCHAR(32),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL,

    CONSTRAINT fk_property_owners_property
        FOREIGN KEY (property_id) REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT uq_property_owners_property_id
        UNIQUE (property_id, id),
    CONSTRAINT chk_property_owners_name_non_blank
        CHECK (LENGTH(TRIM(owner_name)) > 0)
);

CREATE INDEX idx_property_owners_property_active
    ON property_owners(property_id, is_active);

-- Protect owner identity and prevent hard-deletion when posted contributions exist
CREATE OR REPLACE FUNCTION fn_enforce_property_owner_integrity()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF EXISTS (
            SELECT 1 FROM owner_capital_contributions
            WHERE owner_id = OLD.id
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Owner % (%) has capital contributions and cannot be deleted.',
                OLD.owner_name, OLD.id;
        END IF;
        RAISE EXCEPTION 'Financial integrity violation: Property owners cannot be hard-deleted; deactivate the owner instead.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF NEW.id <> OLD.id
           OR NEW.property_id <> OLD.property_id
           OR NEW.created_at <> OLD.created_at
           OR NEW.created_by <> OLD.created_by THEN
            RAISE EXCEPTION 'Financial integrity violation: Owner identity anchor fields are immutable.';
        END IF;

        IF NEW.owner_name <> OLD.owner_name AND EXISTS (
            SELECT 1 FROM owner_capital_contributions
            WHERE owner_id = OLD.id AND status = 'POSTED'
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Cannot rename owner % (%) because posted capital contributions exist.',
                OLD.owner_name, OLD.id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_property_owner_integrity ON property_owners;
CREATE TRIGGER trg_enforce_property_owner_integrity
BEFORE UPDATE OR DELETE ON property_owners
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_property_owner_integrity();

-- 4. Owner Capital Contributions Table
CREATE TABLE owner_capital_contributions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    owner_id UUID NOT NULL,
    contribution_number VARCHAR(64) NOT NULL,
    contribution_method VARCHAR(32) NOT NULL,
    amount NUMERIC(18, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    transaction_date DATE NOT NULL,
    accounting_date DATE NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    verification_mode VARCHAR(32) NOT NULL,
    external_reference VARCHAR(128),
    verified_at TIMESTAMPTZ NOT NULL,
    verified_by VARCHAR(100) NOT NULL,
    verification_notes VARCHAR(500) NOT NULL,
    debit_account_id UUID NOT NULL,
    credit_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    posted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,

    CONSTRAINT chk_owner_cap_method
        CHECK (contribution_method IN ('CASH_CONTRIBUTION', 'BANK_CONTRIBUTION')),
    CONSTRAINT chk_owner_cap_amount
        CHECK (amount > 0.00),
    CONSTRAINT chk_owner_cap_currency
        CHECK (currency = 'INR'),
    CONSTRAINT chk_owner_cap_status
        CHECK (status IN ('POSTED')),
    CONSTRAINT chk_owner_cap_verification_mode
        CHECK (verification_mode IN ('PHYSICAL_CASH_ACKNOWLEDGED', 'MANUAL_STAFF_ATTESTATION')),
    CONSTRAINT chk_owner_cap_method_verification
        CHECK (
            (contribution_method = 'CASH_CONTRIBUTION'
                AND verification_mode = 'PHYSICAL_CASH_ACKNOWLEDGED')
            OR
            (contribution_method = 'BANK_CONTRIBUTION'
                AND verification_mode = 'MANUAL_STAFF_ATTESTATION'
                AND external_reference IS NOT NULL
                AND LENGTH(TRIM(external_reference)) > 0)
        ),
    CONSTRAINT chk_owner_cap_verification_notes
        CHECK (LENGTH(TRIM(verification_notes)) > 0),
    CONSTRAINT uq_owner_cap_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_owner_cap_property_number
        UNIQUE (property_id, contribution_number),
    CONSTRAINT uq_owner_cap_property_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT uq_owner_cap_journal_entry
        UNIQUE (journal_entry_id),
    CONSTRAINT fk_owner_cap_property
        FOREIGN KEY (property_id)
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_owner_cap_owner
        FOREIGN KEY (property_id, owner_id)
        REFERENCES property_owners(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_owner_cap_debit_account
        FOREIGN KEY (property_id, debit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_owner_cap_credit_account
        FOREIGN KEY (property_id, credit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_owner_cap_journal_entry
        FOREIGN KEY (property_id, journal_entry_id)
        REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT
);

CREATE INDEX idx_owner_cap_property_owner
    ON owner_capital_contributions(property_id, owner_id, accounting_date);
CREATE INDEX idx_owner_cap_property_dates
    ON owner_capital_contributions(property_id, accounting_date, posted_at);
CREATE INDEX idx_owner_cap_idempotency
    ON owner_capital_contributions(property_id, idempotency_key);
CREATE UNIQUE INDEX uq_owner_cap_bank_ext_ref
    ON owner_capital_contributions(property_id, LOWER(TRIM(external_reference)))
    WHERE contribution_method = 'BANK_CONTRIBUTION' AND status = 'POSTED';

-- 5. Owner Capital Immutability & V7 Journal Attribution Trigger
CREATE OR REPLACE FUNCTION fn_enforce_owner_capital_immutability()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_expected_debit_code VARCHAR(50);
    v_actual_debit_code VARCHAR(50);
    v_actual_credit_code VARCHAR(50);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Owner capital contributions cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Posted owner capital contributions are strictly immutable. Corrections require a reversal workflow.';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'POSTED' THEN
            RAISE EXCEPTION 'Financial integrity violation: New owner capital contributions must be created in POSTED status (attempted: %)', NEW.status;
        END IF;

        -- 1. Verify owner is active within the same property
        IF NOT EXISTS (
            SELECT 1 FROM property_owners
            WHERE id = NEW.owner_id
              AND property_id = NEW.property_id
              AND is_active = TRUE
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Owner % must exist, belong to property %, and be active.',
                NEW.owner_id, NEW.property_id;
        END IF;

        -- 2. Verify debit and credit accounts match 1010/1020 and 3010 (never revenue 4xxx)
        v_expected_debit_code := CASE NEW.contribution_method
            WHEN 'CASH_CONTRIBUTION' THEN '1010'
            WHEN 'BANK_CONTRIBUTION' THEN '1020'
            ELSE NULL
        END;

        SELECT account_code INTO v_actual_debit_code
        FROM finance_accounts
        WHERE id = NEW.debit_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        SELECT account_code INTO v_actual_credit_code
        FROM finance_accounts
        WHERE id = NEW.credit_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_actual_debit_code IS DISTINCT FROM v_expected_debit_code THEN
            RAISE EXCEPTION 'Financial integrity violation: Contribution method % requires debit account %, got %.',
                NEW.contribution_method, v_expected_debit_code, v_actual_debit_code;
        END IF;

        IF v_actual_credit_code IS DISTINCT FROM '3010' THEN
            RAISE EXCEPTION 'Financial integrity violation: Owner capital contribution must credit account 3010 (Owners Capital), got %.',
                v_actual_credit_code;
        END IF;

        -- 3. Verify linked V7 journal entry is POSTED with matching source, property, amount, currency, and accounting date
        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_entries
            WHERE id = NEW.journal_entry_id
              AND property_id = NEW.property_id
              AND source_type = 'OWNER_CAPITAL_CONTRIBUTION'
              AND source_id = NEW.id
              AND status = 'POSTED'
              AND total_amount = NEW.amount
              AND currency = NEW.currency
              AND accounting_date = NEW.accounting_date
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must belong to property %, have source_type OWNER_CAPITAL_CONTRIBUTION, source_id %, status POSTED, total_amount %, currency %, and accounting_date %.',
                NEW.journal_entry_id, NEW.property_id, NEW.id, NEW.amount, NEW.currency, NEW.accounting_date;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_owner_capital_immutability ON owner_capital_contributions;
CREATE TRIGGER trg_enforce_owner_capital_immutability
BEFORE INSERT OR UPDATE OR DELETE ON owner_capital_contributions
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_owner_capital_immutability();

-- 6. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE owner_capital_contribution_number_seq, finance_journal_entry_number_seq TO pms_app;
GRANT SELECT, INSERT, UPDATE ON property_owners TO pms_app;
GRANT SELECT, INSERT ON owner_capital_contributions TO pms_app;
GRANT SELECT, INSERT ON finance_audit_events TO pms_app;
