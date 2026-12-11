-- V43: Source-bound guest refund request evidence foundation.
-- Creates append-only intent records only. NO approvals, journal postings or payouts.
-- Deliberately NO INSERT/UPDATE/DELETE grant to pms_app or any runtime role.
-- Run only on isolated disposable database until production migration gate is approved.

CREATE TABLE guest_refund_requests (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    folio_id UUID NOT NULL,
    source_type VARCHAR(24) NOT NULL,
    original_advance_receipt_id UUID,
    original_ar_collection_id UUID,
    amount NUMERIC(18,2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(24) NOT NULL DEFAULT 'PENDING_REVIEW',
    reason VARCHAR(500) NOT NULL,
    evidence_reference VARCHAR(255) NOT NULL,
    request_key VARCHAR(128) NOT NULL,
    requested_by VARCHAR(100) NOT NULL,
    requested_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_guest_refund_requests_property_id UNIQUE (property_id, id),
    CONSTRAINT uq_guest_refund_requests_key UNIQUE (property_id, request_key),
    CONSTRAINT fk_guest_refund_request_folio FOREIGN KEY (property_id, folio_id)
        REFERENCES guest_folios(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_refund_request_advance FOREIGN KEY (property_id, original_advance_receipt_id)
        REFERENCES guest_advance_receipts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_refund_request_collection FOREIGN KEY (property_id, original_ar_collection_id)
        REFERENCES guest_ar_collections(property_id, id) ON DELETE RESTRICT,

    CONSTRAINT chk_guest_refund_request_source CHECK (
        (source_type = 'UNAPPLIED_ADVANCE'
            AND original_advance_receipt_id IS NOT NULL AND original_ar_collection_id IS NULL)
        OR (source_type = 'AR_OVERPAYMENT_CREDIT'
            AND original_ar_collection_id IS NOT NULL AND original_advance_receipt_id IS NULL)
    ),
    CONSTRAINT chk_guest_refund_request_amount CHECK (amount > 0.00),
    CONSTRAINT chk_guest_refund_request_currency CHECK (currency = 'INR'),
    CONSTRAINT chk_guest_refund_request_status CHECK (status = 'PENDING_REVIEW'),
    CONSTRAINT chk_guest_refund_request_reason CHECK (
        LENGTH(BTRIM(reason)) BETWEEN 1 AND 500
    ),
    CONSTRAINT chk_guest_refund_request_evidence CHECK (
        LENGTH(BTRIM(evidence_reference)) BETWEEN 1 AND 255
    ),
    CONSTRAINT chk_guest_refund_request_key CHECK (
        LENGTH(BTRIM(request_key)) BETWEEN 8 AND 128
    ),
    CONSTRAINT chk_guest_refund_request_actor CHECK (
        LENGTH(BTRIM(requested_by)) BETWEEN 1 AND 100
    )
);

CREATE INDEX idx_guest_refund_requests_folio
    ON guest_refund_requests(property_id, folio_id, requested_at DESC);

-- The composite source FK guarantees the property, while this check also
-- verifies that the selected payment belongs to this exact guest folio.
-- Source payments must already have been successfully posted.
CREATE FUNCTION fn_v43_validate_guest_refund_request()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_folio_id UUID;
BEGIN
    IF TG_OP = 'DELETE' OR TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Refund request evidence is immutable; no refund workflow is enabled';
    END IF;

    IF NEW.source_type = 'UNAPPLIED_ADVANCE' THEN
        SELECT folio_id INTO v_folio_id
        FROM guest_advance_receipts
        WHERE property_id = NEW.property_id
          AND id = NEW.original_advance_receipt_id
          AND status = 'POSTED';
    ELSIF NEW.source_type = 'AR_OVERPAYMENT_CREDIT' THEN
        SELECT folio_id INTO v_folio_id
        FROM guest_ar_collections
        WHERE property_id = NEW.property_id
          AND id = NEW.original_ar_collection_id
          AND status = 'POSTED';
    ELSE
        RAISE EXCEPTION 'Unknown refund source';
    END IF;

    IF v_folio_id IS NULL OR v_folio_id <> NEW.folio_id THEN
        RAISE EXCEPTION 'Original posted payment does not belong to this refund folio';
    END IF;

    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION fn_v43_validate_guest_refund_request()
    FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v43_validate_guest_refund_request
    BEFORE INSERT OR UPDATE OR DELETE ON guest_refund_requests
    FOR EACH ROW EXECUTE FUNCTION fn_v43_validate_guest_refund_request();

REVOKE ALL ON guest_refund_requests
    FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;
GRANT SELECT ON guest_refund_requests TO pms_app;
