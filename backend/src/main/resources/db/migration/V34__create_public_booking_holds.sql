-- V34: expiring direct-booking holds. Depends on V30-V33 finance migrations
-- being applied before this migration is merged into a deployable branch.
-- This migration is forward-only and contains no guest PII or payment details.
CREATE TABLE public_booking_holds (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL REFERENCES properties(id) ON DELETE RESTRICT,
    room_type_id UUID NOT NULL REFERENCES room_types(id) ON DELETE RESTRICT,
    quote_id UUID NOT NULL,
    check_in_date DATE NOT NULL,
    check_out_date DATE NOT NULL,
    quantity INTEGER NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    expires_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_public_booking_holds_quote UNIQUE (property_id, quote_id),
    CONSTRAINT chk_public_booking_holds_dates CHECK (check_out_date > check_in_date),
    CONSTRAINT chk_public_booking_holds_quantity CHECK (quantity BETWEEN 1 AND 10),
    CONSTRAINT chk_public_booking_holds_status CHECK (
        status IN ('ACTIVE', 'CONSUMED', 'RELEASED', 'EXPIRED')
    )
);

CREATE INDEX idx_public_booking_holds_availability
    ON public_booking_holds (property_id, room_type_id, check_in_date, check_out_date, expires_at)
    WHERE status = 'ACTIVE';

-- pms_app is the constrained runtime; never grant table privileges to public visitors.
REVOKE ALL ON public_booking_holds FROM PUBLIC, pms_auth, pms_finance_admin;
GRANT SELECT, INSERT, UPDATE ON public_booking_holds TO pms_app;
