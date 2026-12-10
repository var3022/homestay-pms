-- V35: approved, property-specific nightly booking tariffs.
-- No rates are inserted by this migration: tariffs and tax treatment require
-- explicit operator approval before any quote is issued.
-- The application role can read approved rates but cannot approve/edit them.
CREATE TABLE public_booking_nightly_tariffs (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL REFERENCES properties(id) ON DELETE RESTRICT,
    room_type_id UUID NOT NULL REFERENCES room_types(id) ON DELETE RESTRICT,
    package_code VARCHAR(60) NOT NULL,
    stay_night DATE NOT NULL,
    nightly_base_rate NUMERIC(12,2) NOT NULL,
    extra_guest_nightly_rate NUMERIC(12,2) NOT NULL DEFAULT 0,
    tax_percent NUMERIC(6,3) NOT NULL,
    base_guests INTEGER NOT NULL,
    max_guests INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
    approved_by VARCHAR(100),
    approved_at TIMESTAMPTZ,
    approval_reference VARCHAR(120),
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT chk_booking_tariff_package CHECK (package_code ~ '^[A-Za-z0-9_-]{1,60}$'),
    CONSTRAINT chk_booking_tariff_rate CHECK (nightly_base_rate > 0 AND extra_guest_nightly_rate >= 0),
    CONSTRAINT chk_booking_tariff_tax CHECK (tax_percent >= 0 AND tax_percent <= 100),
    CONSTRAINT chk_booking_tariff_guests CHECK (base_guests >= 1 AND max_guests >= base_guests),
    CONSTRAINT chk_booking_tariff_status CHECK (status IN ('DRAFT','APPROVED','RETIRED')),
    CONSTRAINT chk_booking_tariff_approval CHECK (
        (status = 'APPROVED' AND approved_by IS NOT NULL AND length(btrim(approved_by)) > 0
            AND approved_at IS NOT NULL AND approval_reference IS NOT NULL
            AND length(btrim(approval_reference)) > 0)
        OR status <> 'APPROVED'
    )
);
-- Exactly one approved rate per room/package/night; a missing night fails closed.
CREATE UNIQUE INDEX uq_booking_approved_night
    ON public_booking_nightly_tariffs(property_id,room_type_id,package_code,stay_night)
    WHERE status='APPROVED';
CREATE INDEX idx_booking_tariffs_lookup
    ON public_booking_nightly_tariffs(property_id,room_type_id,package_code,stay_night,status);
REVOKE ALL ON public_booking_nightly_tariffs FROM PUBLIC, pms_app, pms_auth,
    pms_finance_admin, pms_recon;
GRANT SELECT ON public_booking_nightly_tariffs TO pms_app;

-- Historical approved tariffs are immutable to preserve quote audit evidence.
-- Corrections must be made as newly approved tariff rows for future nights,
-- not by silently rewriting a previously approved record.
CREATE FUNCTION fn_guard_approved_booking_tariff()
RETURNS TRIGGER LANGUAGE plpgsql SET search_path = public, pg_temp AS $$
BEGIN
    IF TG_OP = 'DELETE' AND OLD.status = 'APPROVED' THEN
        RAISE EXCEPTION 'Approved booking tariffs are immutable' USING ERRCODE='PMS01';
    END IF;
    IF TG_OP = 'UPDATE' AND OLD.status = 'APPROVED' THEN
        RAISE EXCEPTION 'Approved booking tariffs are immutable' USING ERRCODE='PMS01';
    END IF;
    RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END;
$$;
CREATE TRIGGER trg_approved_booking_tariff_guard
BEFORE UPDATE OR DELETE ON public_booking_nightly_tariffs
FOR EACH ROW EXECUTE FUNCTION fn_guard_approved_booking_tariff();
REVOKE ALL ON FUNCTION fn_guard_approved_booking_tariff() FROM PUBLIC, pms_app,
    pms_auth, pms_finance_admin, pms_recon;
