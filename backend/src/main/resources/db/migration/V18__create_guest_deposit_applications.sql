-- ============================================================================
-- V18__create_guest_deposit_applications.sql
-- PMS Phase 2 - Step 3.4.3.13B.6A: Guest Advance Deposit Application
-- ============================================================================

-- 1. Sequence for Deposit Application Numbering
CREATE SEQUENCE IF NOT EXISTS guest_deposit_application_number_seq
    START WITH 10001
    INCREMENT BY 1;

-- 2. Expand Existing Check Constraints to Accommodate Deposit Application Operations
ALTER TABLE api_idempotency_keys DROP CONSTRAINT IF EXISTS chk_idempotency_operation;
ALTER TABLE api_idempotency_keys ADD CONSTRAINT chk_idempotency_operation
    CHECK (operation IN ('CREATE_GUEST', 'CREATE_RESERVATION', 'RECORD_ADVANCE_RECEIPT', 'POST_EARNED_ROOM_CHARGE', 'APPLY_ADVANCE_DEPOSIT'));

ALTER TABLE guest_folio_audit_events DROP CONSTRAINT IF EXISTS chk_folio_audit_action;
ALTER TABLE guest_folio_audit_events ADD CONSTRAINT chk_folio_audit_action
    CHECK (action_type IN ('FOLIO_CREATED', 'FOLIO_STATUS_CHANGED', 'FOLIO_LINE_CREATED',
                           'FOLIO_LINE_UPDATED', 'FOLIO_LINE_CANCELLED', 'ADVANCE_RECEIPT_POSTED',
                           'ROOM_CHARGE_POSTED', 'DEPOSIT_APPLIED'));

-- 3. Composite Uniqueness on Prerequisite Tables for Scoped Foreign Keys
ALTER TABLE guest_advance_receipts DROP CONSTRAINT IF EXISTS uq_advance_receipts_composite;
ALTER TABLE guest_advance_receipts ADD CONSTRAINT uq_advance_receipts_composite
    UNIQUE (property_id, id, folio_id, reservation_id, guest_id);

-- 4. Guest Deposit Applications Table
CREATE TABLE guest_deposit_applications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    folio_id UUID NOT NULL,
    reservation_id UUID NOT NULL,
    guest_id UUID NOT NULL,
    advance_receipt_id UUID NOT NULL,
    application_number VARCHAR(64) NOT NULL,
    amount NUMERIC(18, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    debit_account_id UUID NOT NULL,
    credit_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,

    CONSTRAINT chk_deposit_app_amount
        CHECK (amount > 0.00),
    CONSTRAINT chk_deposit_app_currency
        CHECK (currency = 'INR'),
    CONSTRAINT chk_deposit_app_status
        CHECK (status IN ('POSTED', 'REVERSED')),
    CONSTRAINT uq_deposit_app_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_deposit_app_property_number
        UNIQUE (property_id, application_number),
    CONSTRAINT uq_deposit_app_property_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT uq_deposit_app_journal_entry
        UNIQUE (journal_entry_id),
    CONSTRAINT fk_deposit_app_property
        FOREIGN KEY (property_id)
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_deposit_app_folio
        FOREIGN KEY (property_id, folio_id)
        REFERENCES guest_folios(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_deposit_app_folio_res_guest
        FOREIGN KEY (property_id, folio_id, reservation_id, guest_id)
        REFERENCES guest_folios(property_id, id, reservation_id, guest_id) ON DELETE RESTRICT,
    CONSTRAINT fk_deposit_app_advance_receipt
        FOREIGN KEY (property_id, advance_receipt_id, folio_id, reservation_id, guest_id)
        REFERENCES guest_advance_receipts(property_id, id, folio_id, reservation_id, guest_id) ON DELETE RESTRICT,
    CONSTRAINT fk_deposit_app_debit_account
        FOREIGN KEY (property_id, debit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_deposit_app_credit_account
        FOREIGN KEY (property_id, credit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_deposit_app_journal_entry
        FOREIGN KEY (property_id, journal_entry_id)
        REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT
);

CREATE INDEX idx_deposit_app_folio
    ON guest_deposit_applications(property_id, folio_id);
CREATE INDEX idx_deposit_app_receipt
    ON guest_deposit_applications(property_id, advance_receipt_id);
CREATE INDEX idx_deposit_app_applied_at
    ON guest_deposit_applications(property_id, applied_at);
CREATE INDEX idx_deposit_app_idempotency
    ON guest_deposit_applications(property_id, idempotency_key);

-- 5. Deposit Application Immutability & Linkage Enforcement Trigger
CREATE OR REPLACE FUNCTION fn_enforce_deposit_application_immutability()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Deposit applications cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.status = 'POSTED' AND NEW.status <> OLD.status THEN
            RAISE EXCEPTION 'Financial integrity violation: Posted deposit applications cannot be modified or deleted directly. Corrections require an authorized reversal workflow.';
        END IF;

        IF NEW.id <> OLD.id
           OR NEW.property_id <> OLD.property_id
           OR NEW.folio_id <> OLD.folio_id
           OR NEW.reservation_id <> OLD.reservation_id
           OR NEW.guest_id <> OLD.guest_id
           OR NEW.advance_receipt_id <> OLD.advance_receipt_id
           OR NEW.application_number <> OLD.application_number
           OR NEW.amount <> OLD.amount
           OR NEW.currency <> OLD.currency
           OR NEW.debit_account_id <> OLD.debit_account_id
           OR NEW.credit_account_id <> OLD.credit_account_id
           OR NEW.journal_entry_id <> OLD.journal_entry_id
           OR NEW.idempotency_key <> OLD.idempotency_key
           OR NEW.request_fingerprint <> OLD.request_fingerprint
           OR NEW.created_at <> OLD.created_at
           OR NEW.created_by <> OLD.created_by THEN
            RAISE EXCEPTION 'Financial integrity violation: Financial audit attributes of deposit applications are strictly immutable.';
        END IF;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'POSTED' THEN
            RAISE EXCEPTION 'Financial integrity violation: New deposit applications must be created in POSTED status (attempted: %)', NEW.status;
        END IF;

        -- 1. Verify journal entry exists, belongs to same property, is POSTED, and matches amount
        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_entries
            WHERE id = NEW.journal_entry_id
              AND property_id = NEW.property_id
              AND source_type = 'DEPOSIT_APPLICATION'
              AND source_id = NEW.id
              AND status = 'POSTED'
              AND total_amount = NEW.amount
              AND currency = NEW.currency
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must belong to property %, have source_type DEPOSIT_APPLICATION, source_id %, status POSTED, total_amount %, and currency %.',
                NEW.journal_entry_id, NEW.property_id, NEW.id, NEW.amount, NEW.currency;
        END IF;

        -- 2. Verify that the advance receipt referenced is indeed POSTED
        IF NOT EXISTS (
            SELECT 1 FROM guest_advance_receipts
            WHERE id = NEW.advance_receipt_id
              AND property_id = NEW.property_id
              AND folio_id = NEW.folio_id
              AND status = 'POSTED'
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Referenced advance receipt % must exist, belong to property % and folio %, and have status POSTED.',
                NEW.advance_receipt_id, NEW.property_id, NEW.folio_id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_deposit_app_immutability ON guest_deposit_applications;
CREATE TRIGGER trg_enforce_deposit_app_immutability
BEFORE INSERT OR UPDATE OR DELETE ON guest_deposit_applications
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_deposit_application_immutability();

-- 6. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE guest_deposit_application_number_seq TO pms_app;
GRANT SELECT, INSERT ON guest_deposit_applications TO pms_app;
