-- V47: Protect pending/approved advance-refund reservations from later
-- deposit applications that would consume the same liability.
-- No refunds are disbursed or journal-posted by this migration.

CREATE FUNCTION fn_v47_prevent_deposit_application_over_refund_reservation()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path = public, pg_temp
AS $$
DECLARE
    v_original_received NUMERIC(18,2);
    v_original_applied NUMERIC(18,2);
    v_original_reserved NUMERIC(18,2);
    v_folio_received NUMERIC(18,2);
    v_folio_applied NUMERIC(18,2);
    v_folio_reserved NUMERIC(18,2);
BEGIN
    IF NEW.status <> 'POSTED' THEN
        RAISE EXCEPTION 'Refund reservation check requires POSTED deposit applications';
    END IF;

    -- Same order as V45/V46: parent folio lock, then derived source totals.
    PERFORM 1 FROM guest_folios
    WHERE property_id = NEW.property_id AND id = NEW.folio_id
    FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Deposit application folio is missing';
    END IF;

    SELECT COALESCE(SUM(amount),0) INTO v_original_received
    FROM guest_advance_receipts
    WHERE property_id = NEW.property_id AND folio_id = NEW.folio_id
      AND id = NEW.advance_receipt_id AND status = 'POSTED';

    SELECT COALESCE(SUM(amount),0) INTO v_original_applied
    FROM guest_deposit_applications
    WHERE property_id = NEW.property_id AND folio_id = NEW.folio_id
      AND advance_receipt_id = NEW.advance_receipt_id AND status = 'POSTED';

    SELECT COALESCE(SUM(r.amount),0) INTO v_original_reserved
    FROM guest_refund_requests r
    LEFT JOIN guest_refund_review_decisions d
      ON d.property_id = r.property_id AND d.request_id = r.id
    WHERE r.property_id = NEW.property_id AND r.folio_id = NEW.folio_id
      AND r.original_advance_receipt_id = NEW.advance_receipt_id
      AND d.decision IS DISTINCT FROM 'REJECTED';

    SELECT COALESCE(SUM(amount),0) INTO v_folio_received
    FROM guest_advance_receipts
    WHERE property_id = NEW.property_id AND folio_id = NEW.folio_id
      AND status = 'POSTED';

    SELECT COALESCE(SUM(amount),0) INTO v_folio_applied
    FROM guest_deposit_applications
    WHERE property_id = NEW.property_id AND folio_id = NEW.folio_id
      AND status = 'POSTED';

    SELECT COALESCE(SUM(r.amount),0) INTO v_folio_reserved
    FROM guest_refund_requests r
    LEFT JOIN guest_refund_review_decisions d
      ON d.property_id = r.property_id AND d.request_id = r.id
    WHERE r.property_id = NEW.property_id AND r.folio_id = NEW.folio_id
      AND r.source_type = 'UNAPPLIED_ADVANCE'
      AND d.decision IS DISTINCT FROM 'REJECTED';

    IF v_original_applied + NEW.amount + v_original_reserved > v_original_received
       OR v_folio_applied + NEW.amount + v_folio_reserved > v_folio_received THEN
        RAISE EXCEPTION 'Deposit application would consume reserved guest refund liability';
    END IF;

    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION fn_v47_prevent_deposit_application_over_refund_reservation()
    FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v47_preserve_refund_liability
BEFORE INSERT ON guest_deposit_applications
FOR EACH ROW EXECUTE FUNCTION fn_v47_prevent_deposit_application_over_refund_reservation();
