-- V37: checkout cancellation, after V36. Existing quoted amounts and
-- signed evidence remain immutable on cancellation; no deletions or PII.
ALTER TABLE public_booking_checkout_sessions
    DROP CONSTRAINT chk_public_checkout_state;
ALTER TABLE public_booking_checkout_sessions
    ADD CONSTRAINT chk_public_checkout_state CHECK (
        (status = 'PREPARING' AND hold_id IS NULL AND signed_quote IS NULL
            AND expires_at IS NULL)
        OR
        (status IN ('HELD', 'CANCELLED') AND hold_id IS NOT NULL
            AND signed_quote IS NOT NULL AND accommodation IS NOT NULL
            AND extras IS NOT NULL AND taxable_subtotal IS NOT NULL
            AND tax IS NOT NULL AND total IS NOT NULL
            AND payable_now IS NOT NULL AND balance_after_checkin IS NOT NULL
            AND expires_at IS NOT NULL AND total > 0 AND payable_now > 0
            AND balance_after_checkin >= 0
            AND total = payable_now + balance_after_checkin)
    );
