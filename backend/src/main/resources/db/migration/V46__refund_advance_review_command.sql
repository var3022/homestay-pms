-- V46: independently reviewed refund request decision. NO payout authorization.
-- Only source-linked unapplied-advance requests are reviewable here.
-- V44 decision table remains read-only; restricted SECURITY DEFINER entrypoint.

CREATE FUNCTION fn_v46_review_advance_refund_request(
    p_property_id UUID,
    p_request_id UUID,
    p_decision VARCHAR,
    p_decision_reason VARCHAR,
    p_evidence_reference VARCHAR,
    p_actor_id UUID
) RETURNS UUID
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp
AS $$
DECLARE
    v_request RECORD;
    v_existing RECORD;
    v_decision_id UUID;
    v_receipt_total NUMERIC(18,2);
    v_original_applied NUMERIC(18,2);
    v_original_reserved NUMERIC(18,2);
    v_folio_received NUMERIC(18,2);
    v_folio_applied NUMERIC(18,2);
    v_folio_reserved NUMERIC(18,2);
BEGIN
    IF p_property_id IS NULL OR p_request_id IS NULL OR p_actor_id IS NULL
       OR p_decision NOT IN ('APPROVED','REJECTED')
       OR p_decision_reason IS NULL OR LENGTH(BTRIM(p_decision_reason)) NOT BETWEEN 1 AND 500
       OR p_evidence_reference IS NULL OR LENGTH(BTRIM(p_evidence_reference)) NOT BETWEEN 1 AND 255 THEN
        RAISE EXCEPTION 'Invalid independent advance refund review';
    END IF;

    SELECT r.folio_id INTO v_request FROM guest_refund_requests r
    WHERE r.property_id = p_property_id AND r.id = p_request_id
      AND r.source_type = 'UNAPPLIED_ADVANCE';
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Advance refund request not found on property';
    END IF;

    -- The parent folio lock serializes review with request reservation and
    -- deposit application. Recheck the request after acquiring the lock.
    PERFORM 1 FROM guest_folios
    WHERE property_id = p_property_id AND id = v_request.folio_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Refund folio not found';
    END IF;

    SELECT r.folio_id, r.original_advance_receipt_id, r.amount, r.requested_by
       INTO v_request
    FROM guest_refund_requests r
    WHERE r.property_id = p_property_id AND r.id = p_request_id
      AND r.source_type = 'UNAPPLIED_ADVANCE' AND r.status = 'PENDING_REVIEW'
    FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Refund request cannot be reviewed';
    END IF;

    SELECT d.id, d.decision, d.reviewer_staff_user_id, d.decision_reason, d.evidence_reference
    INTO v_existing
    FROM guest_refund_review_decisions d
    WHERE d.property_id = p_property_id AND d.request_id = p_request_id;
    IF FOUND THEN
        IF v_existing.decision = p_decision
          AND v_existing.reviewer_staff_user_id = p_actor_id
          AND v_existing.decision_reason = p_decision_reason
          AND v_existing.evidence_reference = p_evidence_reference THEN
            RETURN v_existing.id;
        END IF;
        RAISE EXCEPTION 'Refund has already received a different review decision';
    END IF;

    IF p_decision = 'APPROVED' THEN
        SELECT amount INTO v_receipt_total FROM guest_advance_receipts
        WHERE property_id = p_property_id AND id = v_request.original_advance_receipt_id
          AND folio_id = v_request.folio_id AND status = 'POSTED' FOR UPDATE;
        IF NOT FOUND THEN
            RAISE EXCEPTION 'Refund source receipt is not posted';
        END IF;

        SELECT COALESCE(SUM(amount),0) INTO v_original_applied FROM guest_deposit_applications
        WHERE property_id = p_property_id AND folio_id = v_request.folio_id
          AND advance_receipt_id = v_request.original_advance_receipt_id AND status = 'POSTED';
        SELECT COALESCE(SUM(r.amount),0) INTO v_original_reserved
        FROM guest_refund_requests r
        LEFT JOIN guest_refund_review_decisions d
          ON d.property_id = r.property_id AND d.request_id = r.id
        WHERE r.property_id = p_property_id AND r.folio_id = v_request.folio_id
          AND r.original_advance_receipt_id = v_request.original_advance_receipt_id
          AND d.decision IS DISTINCT FROM 'REJECTED';

        SELECT COALESCE(SUM(amount),0) INTO v_folio_received FROM guest_advance_receipts
        WHERE property_id = p_property_id AND folio_id = v_request.folio_id AND status = 'POSTED';
        SELECT COALESCE(SUM(amount),0) INTO v_folio_applied FROM guest_deposit_applications
        WHERE property_id = p_property_id AND folio_id = v_request.folio_id AND status = 'POSTED';
        SELECT COALESCE(SUM(r.amount),0) INTO v_folio_reserved
        FROM guest_refund_requests r
        LEFT JOIN guest_refund_review_decisions d
          ON d.property_id = r.property_id AND d.request_id = r.id
        WHERE r.property_id = p_property_id AND r.folio_id = v_request.folio_id
          AND r.source_type = 'UNAPPLIED_ADVANCE' AND d.decision IS DISTINCT FROM 'REJECTED';

        IF v_original_reserved > v_receipt_total - v_original_applied
           OR v_folio_reserved > v_folio_received - v_folio_applied THEN
            RAISE EXCEPTION 'Refund request reservation is no longer covered by available advance liability';
        END IF;
    END IF;

    INSERT INTO guest_refund_review_decisions
       (property_id, request_id, decision, reviewer_staff_user_id, decision_reason, evidence_reference)
    VALUES (p_property_id, p_request_id, p_decision, p_actor_id, p_decision_reason, p_evidence_reference)
    RETURNING id INTO v_decision_id;
    RETURN v_decision_id;
END;
$$;

REVOKE ALL ON FUNCTION fn_v46_review_advance_refund_request(
    UUID,UUID,VARCHAR,VARCHAR,VARCHAR,UUID)
    FROM PUBLIC, pms_auth, pms_finance_admin, pms_recon;
GRANT EXECUTE ON FUNCTION fn_v46_review_advance_refund_request(
    UUID,UUID,VARCHAR,VARCHAR,VARCHAR,UUID) TO pms_app;
