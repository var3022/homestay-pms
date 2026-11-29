-- ============================================================================
-- V17__create_earned_accommodation_charges.sql
-- PMS Phase 2 - Step 3.4.3.13B.5B: Earned Accommodation Charge Posting & Integrity
-- ============================================================================

-- 1. Sequence for Earned Charge Numbering (finance_journal_entry_number_seq is reused from V16)
CREATE SEQUENCE IF NOT EXISTS guest_earned_charge_number_seq
    START WITH 10001
    INCREMENT BY 1;

-- 2. Expand Existing Check Constraints to Accommodate Earned Charge Operations
ALTER TABLE api_idempotency_keys DROP CONSTRAINT IF EXISTS chk_idempotency_operation;
ALTER TABLE api_idempotency_keys ADD CONSTRAINT chk_idempotency_operation 
    CHECK (operation IN ('CREATE_GUEST', 'CREATE_RESERVATION', 'RECORD_ADVANCE_RECEIPT', 'POST_EARNED_ROOM_CHARGE'));

ALTER TABLE guest_folio_audit_events DROP CONSTRAINT IF EXISTS chk_folio_audit_action;
ALTER TABLE guest_folio_audit_events ADD CONSTRAINT chk_folio_audit_action 
    CHECK (action_type IN ('FOLIO_CREATED', 'FOLIO_STATUS_CHANGED', 'FOLIO_LINE_CREATED', 
                           'FOLIO_LINE_UPDATED', 'FOLIO_LINE_CANCELLED', 'ADVANCE_RECEIPT_POSTED',
                           'ROOM_CHARGE_POSTED'));

-- 3. Composite Uniqueness on Prerequisite Tables for Cross-Entity Property Isolation
ALTER TABLE rooms DROP CONSTRAINT IF EXISTS uq_rooms_property_id;
ALTER TABLE rooms ADD CONSTRAINT uq_rooms_property_id UNIQUE (property_id, id);

ALTER TABLE reservation_rooms DROP CONSTRAINT IF EXISTS uq_reservation_rooms_res_id;
ALTER TABLE reservation_rooms ADD CONSTRAINT uq_reservation_rooms_res_id UNIQUE (reservation_id, id);

-- 3B. Enforce Agreed Room Rate Immutability on reservation_rooms
CREATE OR REPLACE FUNCTION fn_enforce_reservation_room_price_immutability()
RETURNS TRIGGER 
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF OLD.unit_price IS NOT NULL AND NEW.unit_price IS DISTINCT FROM OLD.unit_price THEN
            RAISE EXCEPTION 'Financial integrity violation: Agreed reservation room unit_price is immutable once created.';
        END IF;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_reservation_rooms_price_immutable ON reservation_rooms;
CREATE TRIGGER trg_reservation_rooms_price_immutable
BEFORE UPDATE ON reservation_rooms
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_reservation_room_price_immutability();

-- 3C. Explicit Property Rate-Basis & Tax Policy Gate
ALTER TABLE property_financial_settings 
    ADD COLUMN IF NOT EXISTS room_revenue_tax_policy VARCHAR(50) NOT NULL DEFAULT 'UNVERIFIED';

ALTER TABLE property_financial_settings 
    DROP CONSTRAINT IF EXISTS chk_financial_settings_tax_policy;

ALTER TABLE property_financial_settings 
    ADD CONSTRAINT chk_financial_settings_tax_policy 
    CHECK (room_revenue_tax_policy IN ('UNVERIFIED', 'TAX_EXCLUDED_PURE_REVENUE', 'TAX_INCLUSIVE_REQUIRES_SPLIT'));

-- 4. Guest Earned Accommodation Charges Table
CREATE TABLE guest_earned_accommodation_charges (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    folio_id UUID NOT NULL,
    reservation_id UUID NOT NULL,
    guest_id UUID NOT NULL,
    reservation_room_id UUID NOT NULL,
    room_assignment_id UUID NOT NULL,
    room_id UUID NOT NULL,
    service_date DATE NOT NULL,
    charge_number VARCHAR(64) NOT NULL,
    amount NUMERIC(18, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    debit_account_id UUID NOT NULL,
    credit_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    posted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,

    CONSTRAINT chk_earned_charge_amount 
        CHECK (amount >= 0.00),
    CONSTRAINT chk_earned_charge_currency 
        CHECK (currency = 'INR'),
    CONSTRAINT chk_earned_charge_status 
        CHECK (status IN ('POSTED', 'REVERSED')),
    CONSTRAINT uq_earned_charges_property_id 
        UNIQUE (property_id, id),
    CONSTRAINT uq_earned_charges_property_number 
        UNIQUE (property_id, charge_number),
    -- Durable Uniqueness: Prevents double-billing the physical room on the same night
    CONSTRAINT uq_earned_charges_property_room_night 
        UNIQUE (property_id, room_id, service_date),
    -- Assignment Uniqueness: Prevents duplicate charge records for the same assignment record
    CONSTRAINT uq_earned_charges_assignment_night 
        UNIQUE (property_id, room_assignment_id, service_date),
    CONSTRAINT uq_earned_charges_journal_entry 
        UNIQUE (journal_entry_id),
    CONSTRAINT fk_earned_charges_property 
        FOREIGN KEY (property_id) 
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_folio 
        FOREIGN KEY (property_id, folio_id) 
        REFERENCES guest_folios(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_folio_res_guest 
        FOREIGN KEY (property_id, folio_id, reservation_id, guest_id) 
        REFERENCES guest_folios(property_id, id, reservation_id, guest_id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_reservation 
        FOREIGN KEY (property_id, reservation_id) 
        REFERENCES reservations(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_guest_property 
        FOREIGN KEY (guest_id, property_id) 
        REFERENCES guest_property_associations(guest_id, property_id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_reservation_room 
        FOREIGN KEY (reservation_id, reservation_room_id) 
        REFERENCES reservation_rooms(reservation_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_room_assignment 
        FOREIGN KEY (room_assignment_id) 
        REFERENCES room_assignments(id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_room 
        FOREIGN KEY (property_id, room_id) 
        REFERENCES rooms(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_debit_account 
        FOREIGN KEY (property_id, debit_account_id) 
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_credit_account 
        FOREIGN KEY (property_id, credit_account_id) 
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_earned_charges_journal_entry 
        FOREIGN KEY (property_id, journal_entry_id) 
        REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT
);

CREATE INDEX idx_earned_charges_folio 
    ON guest_earned_accommodation_charges(property_id, folio_id);
CREATE INDEX idx_earned_charges_reservation 
    ON guest_earned_accommodation_charges(property_id, reservation_id);
CREATE INDEX idx_earned_charges_service_date 
    ON guest_earned_accommodation_charges(property_id, service_date);
CREATE INDEX idx_earned_charges_room 
    ON guest_earned_accommodation_charges(property_id, room_id, service_date);
CREATE INDEX idx_earned_charges_idempotency 
    ON guest_earned_accommodation_charges(property_id, idempotency_key);

-- 5. Earned Accommodation Charge Immutability & Linkage Enforcement Trigger
CREATE OR REPLACE FUNCTION fn_enforce_earned_charge_immutability()
RETURNS TRIGGER 
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_assign_room UUID;
    v_assign_res_room UUID;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Earned accommodation charges cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Posted earned accommodation charges are immutable.';
    END IF;

    IF TG_OP = 'INSERT' THEN
        -- 1. Verify linked journal entry is POSTED and matches charge amount and currency
        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_entries
            WHERE id = NEW.journal_entry_id
              AND property_id = NEW.property_id
              AND source_type = 'ROOM_CHARGE'
              AND source_id = NEW.id
              AND status = 'POSTED'
              AND total_amount = NEW.amount
              AND currency = NEW.currency
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must belong to property %, have source_type ROOM_CHARGE, source_id %, status POSTED, total_amount %, and currency %.',
                NEW.journal_entry_id, NEW.property_id, NEW.id, NEW.amount, NEW.currency;
        END IF;

        -- 2. Verify room assignment linkage matches physical room and reservation room
        SELECT room_id, reservation_room_id 
        INTO v_assign_room, v_assign_res_room
        FROM room_assignments
        WHERE id = NEW.room_assignment_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Financial integrity violation: Room assignment % does not exist', NEW.room_assignment_id;
        END IF;

        IF v_assign_room <> NEW.room_id THEN
            RAISE EXCEPTION 'Financial integrity violation: Room assignment % is for physical room %, but charge specified %',
                NEW.room_assignment_id, v_assign_room, NEW.room_id;
        END IF;

        IF v_assign_res_room <> NEW.reservation_room_id THEN
            RAISE EXCEPTION 'Financial integrity violation: Room assignment % is for reservation room %, but charge specified %',
                NEW.room_assignment_id, v_assign_res_room, NEW.reservation_room_id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_earned_charge_immutability
BEFORE INSERT OR UPDATE OR DELETE ON guest_earned_accommodation_charges
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_earned_charge_immutability();

-- 6. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE guest_earned_charge_number_seq TO pms_app;
GRANT SELECT, INSERT ON guest_earned_accommodation_charges TO pms_app;
