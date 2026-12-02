-- ============================================================================
-- V25__add_room_assignment_reassignment_audit.sql
-- PMS Phase 2 - Step 3.4.3.13B.16B: Atomic Physical Room Reassignment
-- ============================================================================

-- 1. Expand API Idempotency Operation Constraint (preserving all V13-V24 values)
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
        'COLLECT_GUEST_AR',
        'REASSIGN_ROOM_ASSIGNMENT'
    ));

-- 2. Immutable Room Assignment Reassignment Audit Events Table
CREATE TABLE room_assignment_audit_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL REFERENCES properties(id) ON DELETE RESTRICT,
    reservation_id UUID NOT NULL REFERENCES reservations(id) ON DELETE RESTRICT,
    reservation_room_id UUID NOT NULL REFERENCES reservation_rooms(id) ON DELETE RESTRICT,
    old_assignment_id UUID NOT NULL REFERENCES room_assignments(id) ON DELETE RESTRICT,
    new_assignment_id UUID NOT NULL REFERENCES room_assignments(id) ON DELETE RESTRICT,
    old_room_id UUID NOT NULL REFERENCES rooms(id) ON DELETE RESTRICT,
    new_room_id UUID NOT NULL REFERENCES rooms(id) ON DELETE RESTRICT,
    assigned_from DATE NOT NULL,
    assigned_until DATE NOT NULL,
    performed_by_staff_user_id UUID NULL,
    performed_by_label VARCHAR(100) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT chk_room_reassignment_dates
        CHECK (assigned_until > assigned_from),
    CONSTRAINT chk_room_reassignment_different_rooms
        CHECK (old_room_id <> new_room_id),
    CONSTRAINT chk_room_reassignment_different_assignments
        CHECK (old_assignment_id <> new_assignment_id),
    CONSTRAINT uq_room_reassignment_property_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT uq_room_reassignment_old_assignment
        UNIQUE (old_assignment_id),
    CONSTRAINT uq_room_reassignment_new_assignment
        UNIQUE (new_assignment_id)
);

CREATE INDEX idx_room_reassignment_audit_property_created
    ON room_assignment_audit_events (property_id, created_at DESC);
CREATE INDEX idx_room_reassignment_audit_reservation
    ON room_assignment_audit_events (reservation_id);
CREATE INDEX idx_room_reassignment_audit_old_assignment
    ON room_assignment_audit_events (old_assignment_id);
CREATE INDEX idx_room_reassignment_audit_new_assignment
    ON room_assignment_audit_events (new_assignment_id);

-- 3. Immutability Guard: Prevent UPDATE or DELETE on committed audit rows
CREATE OR REPLACE FUNCTION fn_prevent_room_assignment_audit_mutation()
RETURNS TRIGGER AS $$
BEGIN
    RAISE EXCEPTION 'Audit integrity violation: room_assignment_audit_events rows are immutable and cannot be modified or deleted.';
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_prevent_room_assignment_audit_mutation ON room_assignment_audit_events;
CREATE TRIGGER trg_prevent_room_assignment_audit_mutation
BEFORE UPDATE OR DELETE ON room_assignment_audit_events
FOR EACH ROW
EXECUTE FUNCTION fn_prevent_room_assignment_audit_mutation();

-- 4. Runtime Permissions for Application Principal
DO $$
BEGIN
    IF EXISTS (SELECT FROM pg_roles WHERE rolname = 'pms_app') THEN
        GRANT SELECT, INSERT ON room_assignment_audit_events TO pms_app;
    END IF;
END
$$;
