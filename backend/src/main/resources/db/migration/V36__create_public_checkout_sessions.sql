-- V36: durable idempotency for INTERNAL direct-booking checkout preparation.
-- Applies only after approved finance V30-V33 and booking V34-V35.
-- No guest PII or payment information is stored. No rows are seeded.
CREATE TABLE public_booking_checkout_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL REFERENCES properties(id) ON DELETE RESTRICT,
    request_key_hash CHAR(64) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PREPARING',
    hold_id UUID UNIQUE REFERENCES public_booking_holds(id) ON DELETE RESTRICT,
    signed_quote TEXT,
    accommodation NUMERIC(12,2),
    extras NUMERIC(12,2),
    taxable_subtotal NUMERIC(12,2),
    tax NUMERIC(12,2),
    total NUMERIC(12,2),
    payable_now NUMERIC(12,2),
    balance_after_checkin NUMERIC(12,2),
    expires_at TIMESTAMPTZ,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_public_checkout_idempotency UNIQUE (property_id, request_key_hash),
    CONSTRAINT chk_public_checkout_state CHECK (
       (status = 'PREPARING' AND hold_id IS NULL AND signed_quote IS NULL AND expires_at IS NULL)
       OR
       (status = 'HELD' AND hold_id IS NOT NULL AND signed_quote IS NOT NULL
         AND accommodation IS NOT NULL AND extras IS NOT NULL
         AND taxable_subtotal IS NOT NULL AND tax IS NOT NULL
         AND total IS NOT NULL AND payable_now IS NOT NULL
         AND balance_after_checkin IS NOT NULL AND expires_at IS NOT NULL
         AND total > 0 AND payable_now > 0 AND balance_after_checkin >= 0
         AND total = payable_now + balance_after_checkin)
    )
);
CREATE INDEX idx_public_checkout_expiration
    ON public_booking_checkout_sessions(property_id, expires_at)
    WHERE status = 'HELD';
REVOKE ALL ON public_booking_checkout_sessions FROM PUBLIC, pms_auth, pms_finance_admin, pms_recon;
GRANT SELECT, INSERT, UPDATE ON public_booking_checkout_sessions TO pms_app;
