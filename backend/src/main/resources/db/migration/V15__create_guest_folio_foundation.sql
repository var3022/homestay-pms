-- ============================================================================
-- V15__create_guest_folio_foundation.sql
-- PMS Phase 2 - Step 3.4.3.13B.3B: Guest Folio Foundation and Draft Charges
-- ============================================================================

-- 1. Operational Folio Number Sequence
CREATE SEQUENCE IF NOT EXISTS guest_folio_number_seq 
    START WITH 10001 
    INCREMENT BY 1;

-- 2. Guest Folios Table
CREATE TABLE guest_folios (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    reservation_id UUID NOT NULL,
    guest_id UUID NOT NULL,
    folio_number VARCHAR(64) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'OPEN',
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    estimated_charges NUMERIC(18, 2) NOT NULL DEFAULT 0.00,
    posted_charges NUMERIC(18, 2) NOT NULL DEFAULT 0.00,
    posted_payments NUMERIC(18, 2) NOT NULL DEFAULT 0.00,
    posted_balance NUMERIC(18, 2) NOT NULL DEFAULT 0.00,
    opened_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    closed_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL DEFAULT 'SYSTEM',
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL DEFAULT 'SYSTEM',
    version BIGINT NOT NULL DEFAULT 0,

    CONSTRAINT chk_guest_folios_status 
        CHECK (status IN ('OPEN', 'CLOSED', 'VOIDED', 'ARCHIVED')),
    CONSTRAINT chk_guest_folios_currency 
        CHECK (currency = 'INR'),
    CONSTRAINT chk_guest_folios_zero_posted 
        CHECK (posted_charges = 0.00 AND posted_payments = 0.00 AND posted_balance = 0.00),
    CONSTRAINT chk_guest_folios_estimated 
        CHECK (estimated_charges >= 0.00),
    CONSTRAINT uq_guest_folios_property_id 
        UNIQUE (property_id, id),
    CONSTRAINT uq_guest_folios_property_reservation 
        UNIQUE (property_id, reservation_id),
    CONSTRAINT uq_guest_folios_property_folio_number 
        UNIQUE (property_id, folio_number),
    CONSTRAINT fk_guest_folios_property 
        FOREIGN KEY (property_id) 
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_folios_reservation 
        FOREIGN KEY (property_id, reservation_id) 
        REFERENCES reservations(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_folios_guest_property 
        FOREIGN KEY (guest_id, property_id) 
        REFERENCES guest_property_associations(guest_id, property_id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_folios_guest 
        FOREIGN KEY (guest_id) 
        REFERENCES guests(id) ON DELETE RESTRICT
);

CREATE INDEX idx_guest_folios_reservation 
    ON guest_folios(property_id, reservation_id);
CREATE INDEX idx_guest_folios_guest 
    ON guest_folios(property_id, guest_id);
CREATE INDEX idx_guest_folios_status 
    ON guest_folios(property_id, status);

-- 3. Folio Guest Reservation Validation Trigger
CREATE OR REPLACE FUNCTION fn_validate_folio_guest_reservation()
RETURNS TRIGGER 
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_primary_guest UUID;
    v_is_assoc BOOLEAN;
BEGIN
    SELECT primary_guest_id INTO v_primary_guest
    FROM reservations
    WHERE id = NEW.reservation_id AND property_id = NEW.property_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Financial integrity violation: Reservation % does not exist on property %', 
            NEW.reservation_id, NEW.property_id;
    END IF;

    IF v_primary_guest = NEW.guest_id THEN
        RETURN NEW;
    END IF;

    SELECT EXISTS (
        SELECT 1 FROM reservation_guests
        WHERE reservation_id = NEW.reservation_id AND guest_id = NEW.guest_id
    ) INTO v_is_assoc;

    IF NOT v_is_assoc THEN
        RAISE EXCEPTION 'Financial integrity violation: Guest % is not associated with reservation % on property %', 
            NEW.guest_id, NEW.reservation_id, NEW.property_id;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_validate_folio_guest_reservation
BEFORE INSERT OR UPDATE OF guest_id, reservation_id, property_id ON guest_folios
FOR EACH ROW
EXECUTE FUNCTION fn_validate_folio_guest_reservation();

-- 4. Guest Folio Lines Table (Draft & Scheduled Charges Only)
CREATE TABLE guest_folio_lines (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    folio_id UUID NOT NULL,
    reservation_room_id UUID,
    line_number INT NOT NULL,
    line_type VARCHAR(32) NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'DRAFT',
    charge_date DATE NOT NULL,
    description VARCHAR(255) NOT NULL,
    unit_price NUMERIC(18, 2) NOT NULL,
    quantity INT NOT NULL DEFAULT 1,
    amount NUMERIC(18, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL,

    CONSTRAINT chk_folio_lines_type CHECK (
        line_type IN ('ROOM_CHARGE', 'EXTRA_PERSON', 'EXTRA_BED', 'FOOD_BEVERAGE', 
                      'LAUNDRY', 'DAMAGE_FEE', 'CANCELLATION_FEE', 'DISCOUNT', 'ALLOWANCE')
    ),
    CONSTRAINT chk_folio_lines_status 
        CHECK (status IN ('DRAFT', 'SCHEDULED', 'CANCELLED')),
    CONSTRAINT chk_folio_lines_qty 
        CHECK (quantity > 0),
    CONSTRAINT chk_folio_lines_amount 
        CHECK (amount = ROUND(unit_price * quantity, 2)),
    CONSTRAINT uq_guest_folio_lines_property_id 
        UNIQUE (property_id, id),
    CONSTRAINT uq_guest_folio_lines_sequence 
        UNIQUE (property_id, folio_id, line_number),
    CONSTRAINT fk_folio_lines_property 
        FOREIGN KEY (property_id) 
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_folio_lines_folio 
        FOREIGN KEY (property_id, folio_id) 
        REFERENCES guest_folios(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_folio_lines_reservation_room 
        FOREIGN KEY (reservation_room_id) 
        REFERENCES reservation_rooms(id) ON DELETE RESTRICT
);

CREATE INDEX idx_folio_lines_folio 
    ON guest_folio_lines(property_id, folio_id);
CREATE INDEX idx_folio_lines_charge_date 
    ON guest_folio_lines(property_id, charge_date);
CREATE INDEX idx_folio_lines_room 
    ON guest_folio_lines(reservation_room_id);

-- 5. Folio Line Reservation Room Validation Trigger
CREATE OR REPLACE FUNCTION fn_validate_folio_line_room()
RETURNS TRIGGER 
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_res_id UUID;
    v_prop_id UUID;
    v_folio_res_id UUID;
BEGIN
    IF NEW.reservation_room_id IS NOT NULL THEN
        SELECT r.property_id, r.id INTO v_prop_id, v_res_id
        FROM reservation_rooms rr
        JOIN reservations r ON r.id = rr.reservation_id
        WHERE rr.id = NEW.reservation_room_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Financial integrity violation: Reservation room % does not exist', NEW.reservation_room_id;
        END IF;

        SELECT reservation_id INTO v_folio_res_id
        FROM guest_folios
        WHERE id = NEW.folio_id AND property_id = NEW.property_id;

        IF v_prop_id <> NEW.property_id OR v_res_id <> v_folio_res_id THEN
            RAISE EXCEPTION 'Financial integrity violation: Reservation room % does not belong to folio % reservation %', 
                NEW.reservation_room_id, NEW.folio_id, v_folio_res_id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_validate_folio_line_room
BEFORE INSERT OR UPDATE OF reservation_room_id, folio_id, property_id ON guest_folio_lines
FOR EACH ROW
EXECUTE FUNCTION fn_validate_folio_line_room();

-- 6. Folio Line Immutability Trigger
CREATE OR REPLACE FUNCTION fn_enforce_folio_line_immutability()
RETURNS TRIGGER 
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Folio lines cannot be deleted. Transition to CANCELLED instead.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        -- Prevent modification of structural relational fields
        IF OLD.id <> NEW.id OR OLD.property_id <> NEW.property_id OR OLD.folio_id <> NEW.folio_id OR OLD.line_number <> NEW.line_number THEN
            RAISE EXCEPTION 'Financial integrity violation: Structural folio line keys (id, property_id, folio_id, line_number) are immutable.';
        END IF;

        -- Terminal state check
        IF OLD.status = 'CANCELLED' THEN
            RAISE EXCEPTION 'Financial integrity violation: Cancelled folio lines are terminal and immutable.';
        END IF;

        -- Prohibit posting transitions in V15
        IF NEW.status NOT IN ('DRAFT', 'SCHEDULED', 'CANCELLED') THEN
            RAISE EXCEPTION 'Financial integrity violation: Status % is not supported in V15.', NEW.status;
        END IF;

        -- Ensure immutability cannot be bypassed by modifying status and financial fields in the same statement
        IF OLD.status <> 'CANCELLED' AND NEW.status = 'CANCELLED' THEN
            IF OLD.amount <> NEW.amount OR OLD.unit_price <> NEW.unit_price OR OLD.quantity <> NEW.quantity 
               OR OLD.charge_date <> NEW.charge_date OR OLD.line_type <> NEW.line_type 
               OR OLD.reservation_room_id IS DISTINCT FROM NEW.reservation_room_id THEN
                RAISE EXCEPTION 'Financial integrity violation: Cannot modify financial fields while cancelling a folio line.';
            END IF;
        END IF;

        -- Immutable creation metadata
        IF OLD.created_at <> NEW.created_at OR OLD.created_by <> NEW.created_by THEN
            RAISE EXCEPTION 'Financial integrity violation: Line created_at and created_by are immutable.';
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_folio_line_immutability
BEFORE UPDATE OR DELETE ON guest_folio_lines
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_folio_line_immutability();

-- 7. Folio Immutability Trigger (Prevent Folio Deletion & Structural Mutation)
CREATE OR REPLACE FUNCTION fn_enforce_guest_folio_immutability()
RETURNS TRIGGER 
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Guest folios cannot be deleted. Transition status to VOIDED if authorized.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.id <> NEW.id OR OLD.property_id <> NEW.property_id OR OLD.reservation_id <> NEW.reservation_id 
           OR OLD.guest_id <> NEW.guest_id OR OLD.folio_number <> NEW.folio_number THEN
            RAISE EXCEPTION 'Financial integrity violation: Folio id, property_id, reservation_id, guest_id, and folio_number are immutable.';
        END IF;

        IF OLD.created_at <> NEW.created_at OR OLD.created_by <> NEW.created_by THEN
            RAISE EXCEPTION 'Financial integrity violation: Folio created_at and created_by are immutable.';
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_enforce_guest_folio_immutability
BEFORE UPDATE OR DELETE ON guest_folios
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_guest_folio_immutability();

-- 8. Guest Folio Audit Events Table
CREATE TABLE guest_folio_audit_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    folio_id UUID NOT NULL,
    actor_id VARCHAR(100) NOT NULL,
    action_type VARCHAR(50) NOT NULL,
    payload JSONB NOT NULL,
    performed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_folio_audit_action 
        CHECK (action_type IN ('FOLIO_CREATED', 'FOLIO_STATUS_CHANGED', 'FOLIO_LINE_CREATED', 'FOLIO_LINE_UPDATED', 'FOLIO_LINE_CANCELLED')),
    CONSTRAINT fk_folio_audit_property 
        FOREIGN KEY (property_id) 
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_folio_audit_folio 
        FOREIGN KEY (property_id, folio_id) 
        REFERENCES guest_folios(property_id, id) ON DELETE RESTRICT
);

CREATE INDEX idx_folio_audit_folio 
    ON guest_folio_audit_events(property_id, folio_id, performed_at);

-- Prevent mutation of audit events
CREATE OR REPLACE FUNCTION fn_prevent_folio_audit_mutation()
RETURNS TRIGGER 
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    RAISE EXCEPTION 'Security violation: Folio audit records are immutable and append-only.';
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_prevent_folio_audit_mutation
BEFORE UPDATE OR DELETE ON guest_folio_audit_events
FOR EACH ROW
EXECUTE FUNCTION fn_prevent_folio_audit_mutation();

-- 9. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE guest_folio_number_seq TO pms_app;
GRANT SELECT, INSERT, UPDATE ON guest_folios TO pms_app;
GRANT SELECT, INSERT, UPDATE ON guest_folio_lines TO pms_app;
GRANT SELECT, INSERT ON guest_folio_audit_events TO pms_app;
