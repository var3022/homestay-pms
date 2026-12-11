-- V45: source-linked UNAPPLIED ADVANCE refund request command only.
-- No refund settlement, bank payout, journal mutation, or AR credit refund.
-- SECURITY DEFINER validates the authenticated staff identity a second time at SQL level.
-- The application principal only gets EXECUTE on this narrow function; V43 table stays read-only.

CREATE FUNCTION fn_v45_submit_advance_refund_request(
    p_property_id UUID,
    p_folio_id UUID,
    p_original_receipt_id UUID,
    p_amount NUMERIC,
    p_reason VARCHAR,
    p_evidence_reference VARCHAR,
    p_request_key VARCHAR,
    p_actor_id UUID
) RETURNS UUID
LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp
AS $$
DECLARE
    v_id UUID;
    v_original_amount NUMERIC(18,2);
    v_applied_original NUMERIC(18,2);
    v_reserved_original NUMERIC(18,2);
    v_received_folio NUMERIC(18,2);
    v_applied_folio NUMERIC(18,2);
    v_reserved_folio NUMERIC(18,2);
    v_existing RECORD;
BEGIN
    IF p_property_id IS NULL OR p_folio_id IS NULL OR p_original_receipt_id IS NULL
       OR p_actor_id IS NULL OR p_amount IS NULL
       OR p_amount <= 0 OR p_amount <> ROUND(p_amount, 2)
       OR p_reason IS NULL OR LENGTH(BTRIM(p_reason)) NOT BETWEEN 1 AND 500
       OR p_evidence_reference IS NULL OR LENGTH(BTRIM(p_evidence_reference)) NOT BETWEEN 1 AND 255
       OR p_request_key IS NULL OR LENGTH(BTRIM(p_request_key)) NOT BETWEEN 8 AND 128 THEN
        RAISE EXCEPTION 'Invalid advance refund request inputs';
    END IF;

    -- Lock the folio BEFORE the source payment and aggregate checks. Deposit
    -- application and refund requests must serialize using the same folio lock.
    PERFORM 1 FROM guest_folios
      WHERE property_id = p_property_id AND id = p_folio_id FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Refund folio not found for the requested property';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM staff_users u WHERE u.id = p_actor_id
          AND u.is_active AND NOT u.is_locked
          AND (
              EXISTS (SELECT 1 FROM staff_global_roles g
                  WHERE g.staff_user_id = u.id AND g.role_code = 'SUPER_ADMIN')
              OR EXISTS (SELECT 1 FROM staff_property_roles r
                  WHERE r.staff_user_id = u.id AND r.property_id = p_property_id
                    AND r.role_code IN ('PROPERTY_ADMIN','RECEPTIONIST'))
          )
    ) THEN
        RAISE EXCEPTION 'Requester is not an active authorized staff member for this property';
    END IF;

    -- Idempotent replay must match every immutable request field.
    SELECT id, folio_id, original_advance_receipt_id, source_type, amount,
           reason, evidence_reference, requested_by
      INTO v_existing
      FROM guest_refund_requests
      WHERE property_id = p_property_id AND request_key = p_request_key;
    IF FOUND THEN
        IF v_existing.folio_id = p_folio_id
            AND v_existing.original_advance_receipt_id = p_original_receipt_id
            AND v_existing.source_type = 'UNAPPLIED_ADVANCE'
            AND v_existing.amount = p_amount
            AND v_existing.reason = p_reason
            AND v_existing.evidence_reference = p_evidence_reference
            AND v_existing.requested_by = p_actor_id::TEXT THEN
            RETURN v_existing.id;
        END IF;
        RAISE EXCEPTION 'Refund request key was reused for different details';
    END IF;

    SELECT r.amount INTO v_original_amount
    FROM guest_advance_receipts r
    WHERE r.property_id = p_property_id AND r.folio_id = p_folio_id
      AND r.id = p_original_receipt_id AND r.status = 'POSTED'
    FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Original posted advance receipt was not found on this folio';
    END IF;

    SELECT COALESCE(SUM(a.amount),0) INTO v_applied_original
    FROM guest_deposit_applications a
    WHERE a.property_id = p_property_id AND a.folio_id = p_folio_id
      AND a.advance_receipt_id = p_original_receipt_id AND a.status = 'POSTED';

    SELECT COALESCE(SUM(r.amount),0) INTO v_reserved_original
    FROM guest_refund_requests r
    LEFT JOIN guest_refund_review_decisions d
      ON d.property_id = r.property_id AND d.request_id = r.id
    WHERE r.property_id = p_property_id AND r.folio_id = p_folio_id
      AND r.original_advance_receipt_id = p_original_receipt_id
      AND d.decision IS DISTINCT FROM 'REJECTED';

    SELECT COALESCE(SUM(r.amount),0) INTO v_received_folio
    FROM guest_advance_receipts r
    WHERE r.property_id = p_property_id AND r.folio_id = p_folio_id AND r.status = 'POSTED';

    SELECT COALESCE(SUM(a.amount),0) INTO v_applied_folio
    FROM guest_deposit_applications a
    WHERE a.property_id = p_property_id AND a.folio_id = p_folio_id AND a.status = 'POSTED';

    SELECT COALESCE(SUM(r.amount),0) INTO v_reserved_folio
    FROM guest_refund_requests r
    LEFT JOIN guest_refund_review_decisions d
      ON d.property_id = r.property_id AND d.request_id = r.id
    WHERE r.property_id = p_property_id AND r.folio_id = p_folio_id
      AND r.source_type = 'UNAPPLIED_ADVANCE'
      AND d.decision IS DISTINCT FROM 'REJECTED';

    IF p_amount > v_original_amount - v_applied_original - v_reserved_original
       OR p_amount > v_received_folio - v_applied_folio - v_reserved_folio THEN
        RAISE EXCEPTION 'Refund request exceeds unreserved original receipt or folio advance liability';
    END IF;

    INSERT INTO guest_refund_requests
        (property_id, folio_id, source_type, original_advance_receipt_id,
         amount, reason, evidence_reference, request_key, requested_by)
    VALUES
        (p_property_id, p_folio_id, 'UNAPPLIED_ADVANCE', p_original_receipt_id,
         p_amount, p_reason, p_evidence_reference, p_request_key, p_actor_id::TEXT)
    RETURNING id INTO v_id;
    RETURN v_id;
END;
$$;

REVOKE ALL ON FUNCTION fn_v45_submit_advance_refund_request(
    UUID,UUID,UUID,NUMERIC,VARCHAR,VARCHAR,VARCHAR,UUID)
    FROM PUBLIC, pms_auth, pms_finance_admin, pms_recon;
GRANT EXECUTE ON FUNCTION fn_v45_submit_advance_refund_request(
    UUID,UUID,UUID,NUMERIC,VARCHAR,VARCHAR,VARCHAR,UUID) TO pms_app;
