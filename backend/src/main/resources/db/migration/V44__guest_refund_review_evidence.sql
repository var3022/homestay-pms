-- V44: Independent refund-review evidence, NOT payout authorization.
-- Append-only decision log; no runtime role may write to this table.
-- A decision does not release funds or change refund request status.

CREATE TABLE guest_refund_review_decisions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    request_id UUID NOT NULL,
    decision VARCHAR(16) NOT NULL,
    reviewer_staff_user_id UUID NOT NULL,
    decision_reason VARCHAR(500) NOT NULL,
    evidence_reference VARCHAR(255) NOT NULL,
    decided_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_refund_review_property_id UNIQUE (property_id, id),
    CONSTRAINT uq_refund_review_request UNIQUE (property_id, request_id),
    CONSTRAINT fk_refund_review_request FOREIGN KEY (property_id, request_id)
        REFERENCES guest_refund_requests(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_refund_review_staff FOREIGN KEY (reviewer_staff_user_id)
        REFERENCES staff_users(id) ON DELETE RESTRICT,
    CONSTRAINT chk_refund_review_decision CHECK (decision IN ('APPROVED', 'REJECTED')),
    CONSTRAINT chk_refund_review_reason CHECK (LENGTH(BTRIM(decision_reason)) BETWEEN 1 AND 500),
    CONSTRAINT chk_refund_review_evidence CHECK (LENGTH(BTRIM(evidence_reference)) BETWEEN 1 AND 255)
);

CREATE INDEX idx_refund_review_property_date
    ON guest_refund_review_decisions(property_id, decided_at DESC);

CREATE FUNCTION fn_v44_validate_guest_refund_review()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_requested_by TEXT;
    v_requester_id UUID;
    v_active BOOLEAN;
    v_locked BOOLEAN;
    v_can_review BOOLEAN;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Guest refund review decisions are immutable';
    END IF;

    SELECT r.requested_by INTO v_requested_by
    FROM guest_refund_requests r
    WHERE r.property_id = NEW.property_id
      AND r.id = NEW.request_id
      AND r.status = 'PENDING_REVIEW'
    FOR UPDATE;

    IF v_requested_by IS NULL THEN
        RAISE EXCEPTION 'Refund review must reference a pending request for this property';
    END IF;

    -- V43 stores a text actor. Refuse approval until it contains an exact
    -- verified staff UUID, so a spelling variant/email cannot bypass self-review.
    IF v_requested_by !~* '^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$' THEN
        RAISE EXCEPTION 'Refund requester identity is not a verified staff UUID';
    END IF;
    v_requester_id := v_requested_by::UUID;

    IF v_requester_id = NEW.reviewer_staff_user_id THEN
        RAISE EXCEPTION 'Refund requester cannot review their own request';
    END IF;

    IF NOT EXISTS (SELECT 1 FROM staff_users u
        WHERE u.id = v_requester_id AND u.is_active AND NOT u.is_locked) THEN
        RAISE EXCEPTION 'Refund requester's staff identity is not active';
    END IF;

    SELECT u.is_active, u.is_locked
    INTO v_active, v_locked
    FROM staff_users u WHERE u.id = NEW.reviewer_staff_user_id;

    IF NOT FOUND OR NOT v_active OR v_locked THEN
        RAISE EXCEPTION 'Refund reviewer must be an active unlocked staff user';
    END IF;

    SELECT (
        EXISTS (
            SELECT 1 FROM staff_global_roles g
            WHERE g.staff_user_id = NEW.reviewer_staff_user_id
              AND g.role_code = 'SUPER_ADMIN'
        ) OR EXISTS (
            SELECT 1 FROM staff_property_roles p
            WHERE p.staff_user_id = NEW.reviewer_staff_user_id
              AND p.property_id = NEW.property_id
              AND p.role_code = 'PROPERTY_ADMIN'
        )
    ) INTO v_can_review;

    IF NOT v_can_review THEN
        RAISE EXCEPTION 'Refund reviewer requires property administrator or super administrator role';
    END IF;

    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION fn_v44_validate_guest_refund_review()
    FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v44_validate_guest_refund_review
BEFORE INSERT OR UPDATE OR DELETE ON guest_refund_review_decisions
FOR EACH ROW EXECUTE FUNCTION fn_v44_validate_guest_refund_review();

REVOKE ALL ON guest_refund_review_decisions
    FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;
GRANT SELECT ON guest_refund_review_decisions TO pms_app;
