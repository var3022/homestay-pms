-- ============================================================================
-- V16__create_guest_advance_receipts.sql
-- PMS Phase 2 - Step 3.4.3.13B.4A: Guest Advance Receipts and Atomic Ledger Posting
-- ============================================================================

-- 1. Sequences for Advance Receipts and Journal Entry Numbering
CREATE SEQUENCE IF NOT EXISTS guest_advance_receipt_number_seq
    START WITH 10001
    INCREMENT BY 1;

CREATE SEQUENCE IF NOT EXISTS finance_journal_entry_number_seq
    START WITH 10001
    INCREMENT BY 1;

-- 2. Expand Existing Check Constraints to Accommodate Advance Receipt Operations
ALTER TABLE api_idempotency_keys DROP CONSTRAINT IF EXISTS chk_idempotency_operation;
ALTER TABLE api_idempotency_keys ADD CONSTRAINT chk_idempotency_operation 
    CHECK (operation IN ('CREATE_GUEST', 'CREATE_RESERVATION', 'RECORD_ADVANCE_RECEIPT'));

ALTER TABLE guest_folio_audit_events DROP CONSTRAINT IF EXISTS chk_folio_audit_action;
ALTER TABLE guest_folio_audit_events ADD CONSTRAINT chk_folio_audit_action 
    CHECK (action_type IN ('FOLIO_CREATED', 'FOLIO_STATUS_CHANGED', 'FOLIO_LINE_CREATED', 
                           'FOLIO_LINE_UPDATED', 'FOLIO_LINE_CANCELLED', 'ADVANCE_RECEIPT_POSTED'));

ALTER TABLE finance_journal_entries ALTER COLUMN idempotency_key TYPE VARCHAR(128);

-- Add composite unique constraint to guest_folios for composite foreign key validation
ALTER TABLE guest_folios DROP CONSTRAINT IF EXISTS uq_guest_folios_property_id_res_guest;
ALTER TABLE guest_folios ADD CONSTRAINT uq_guest_folios_property_id_res_guest 
    UNIQUE (property_id, id, reservation_id, guest_id);

-- 3. Guest Advance Receipts Table
CREATE TABLE guest_advance_receipts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    folio_id UUID NOT NULL,
    reservation_id UUID NOT NULL,
    guest_id UUID NOT NULL,
    receipt_number VARCHAR(64) NOT NULL,
    payment_method VARCHAR(32) NOT NULL,
    amount NUMERIC(18, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    verification_mode VARCHAR(32) NOT NULL DEFAULT 'MANUAL_STAFF_ATTESTATION',
    debit_account_id UUID NOT NULL,
    credit_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    external_reference VARCHAR(128),
    verified_at TIMESTAMPTZ,
    verified_by VARCHAR(100),
    verification_notes VARCHAR(255),
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    received_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL,

    CONSTRAINT chk_advance_receipt_amount 
        CHECK (amount > 0.00),
    CONSTRAINT chk_advance_receipt_currency 
        CHECK (currency = 'INR'),
    CONSTRAINT chk_advance_receipt_method 
        CHECK (payment_method IN ('CASH', 'UPI', 'BANK_TRANSFER')),
    CONSTRAINT chk_advance_receipt_status 
        CHECK (status IN ('DRAFT', 'VERIFIED', 'POSTED', 'VOIDED')),
    CONSTRAINT chk_advance_receipt_verification_mode 
        CHECK (verification_mode IN ('PHYSICAL_CASH_ACKNOWLEDGED', 'MANUAL_STAFF_ATTESTATION', 'AUTOMATED_BANK_RECONCILIATION')),
    CONSTRAINT chk_advance_receipt_verification 
        CHECK (
            (payment_method = 'CASH' AND verification_mode = 'PHYSICAL_CASH_ACKNOWLEDGED')
            OR (
                payment_method IN ('UPI', 'BANK_TRANSFER')
                AND verification_mode = 'MANUAL_STAFF_ATTESTATION'
                AND external_reference IS NOT NULL
                AND verified_at IS NOT NULL
                AND verified_by IS NOT NULL
                AND verification_notes IS NOT NULL
            )
        ),
    CONSTRAINT uq_advance_receipts_property_id 
        UNIQUE (property_id, id),
    CONSTRAINT uq_advance_receipts_property_receipt_number 
        UNIQUE (property_id, receipt_number),
    CONSTRAINT uq_advance_receipts_property_idempotency 
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT uq_advance_receipts_journal_entry 
        UNIQUE (journal_entry_id),
    CONSTRAINT fk_advance_receipts_property 
        FOREIGN KEY (property_id) 
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_receipts_folio 
        FOREIGN KEY (property_id, folio_id) 
        REFERENCES guest_folios(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_receipts_folio_res_guest 
        FOREIGN KEY (property_id, folio_id, reservation_id, guest_id) 
        REFERENCES guest_folios(property_id, id, reservation_id, guest_id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_receipts_reservation 
        FOREIGN KEY (property_id, reservation_id) 
        REFERENCES reservations(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_receipts_guest 
        FOREIGN KEY (guest_id) 
        REFERENCES guests(id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_receipts_debit_account 
        FOREIGN KEY (property_id, debit_account_id) 
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_receipts_credit_account 
        FOREIGN KEY (property_id, credit_account_id) 
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_receipts_journal_entry 
        FOREIGN KEY (property_id, journal_entry_id) 
        REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT
);

CREATE INDEX idx_advance_receipts_folio 
    ON guest_advance_receipts(property_id, folio_id);
CREATE INDEX idx_advance_receipts_reservation 
    ON guest_advance_receipts(property_id, reservation_id);
CREATE INDEX idx_advance_receipts_received_at 
    ON guest_advance_receipts(property_id, received_at);
CREATE INDEX idx_advance_receipts_idempotency 
    ON guest_advance_receipts(property_id, idempotency_key);

-- 4. Advance Receipt Immutability Trigger
CREATE OR REPLACE FUNCTION fn_enforce_advance_receipt_immutability()
RETURNS TRIGGER 
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Advance receipts cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.status = 'POSTED' AND NEW.status <> OLD.status THEN
            RAISE EXCEPTION 'Financial integrity violation: Posted advance receipts cannot be modified or voided directly. Corrections require an authorized reversal workflow.';
        END IF;

        IF OLD.id <> NEW.id OR OLD.property_id <> NEW.property_id OR OLD.folio_id <> NEW.folio_id 
           OR OLD.reservation_id <> NEW.reservation_id OR OLD.guest_id <> NEW.guest_id 
           OR OLD.receipt_number <> NEW.receipt_number OR OLD.amount <> NEW.amount 
           OR OLD.currency <> NEW.currency OR OLD.payment_method <> NEW.payment_method 
           OR OLD.verification_mode <> NEW.verification_mode
           OR OLD.debit_account_id <> NEW.debit_account_id OR OLD.credit_account_id <> NEW.credit_account_id 
           OR OLD.journal_entry_id <> NEW.journal_entry_id OR OLD.idempotency_key <> NEW.idempotency_key 
           OR OLD.request_fingerprint <> NEW.request_fingerprint OR OLD.created_at <> NEW.created_at 
           OR OLD.created_by <> NEW.created_by OR OLD.received_at <> NEW.received_at
           OR (OLD.verified_at IS NOT NULL AND OLD.verified_at <> NEW.verified_at)
           OR (OLD.verified_by IS NOT NULL AND OLD.verified_by <> NEW.verified_by)
           OR (OLD.verification_notes IS NOT NULL AND OLD.verification_notes <> NEW.verification_notes) THEN
            RAISE EXCEPTION 'Financial integrity violation: Posted advance receipt fields are immutable.';
        END IF;
    END IF;

    IF TG_OP IN ('INSERT', 'UPDATE') THEN
        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_entries
            WHERE id = NEW.journal_entry_id
              AND property_id = NEW.property_id
              AND source_type = 'ADVANCE_RECEIPT'
              AND source_id = NEW.id
              AND status = 'POSTED'
              AND total_amount = NEW.amount
              AND currency = NEW.currency
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must belong to property %, have source_type ADVANCE_RECEIPT, source_id %, status POSTED, total_amount %, and currency %.',
                NEW.journal_entry_id, NEW.property_id, NEW.id, NEW.amount, NEW.currency;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_advance_receipt_immutability
BEFORE INSERT OR UPDATE OR DELETE ON guest_advance_receipts
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_advance_receipt_immutability();

-- 5. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE guest_advance_receipt_number_seq, finance_journal_entry_number_seq TO pms_app;
GRANT SELECT, INSERT, UPDATE ON guest_advance_receipts TO pms_app;
