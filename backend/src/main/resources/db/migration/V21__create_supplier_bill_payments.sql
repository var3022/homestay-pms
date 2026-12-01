-- ============================================================================
-- V21__create_supplier_bill_payments.sql
-- PMS Phase 2 - Step 3.4.3.13B.9A: Supplier Bill Payments & Liability Settlement
-- ============================================================================

-- 1. Sequence for Supplier Bill Payment Numbering
CREATE SEQUENCE IF NOT EXISTS supplier_bill_payment_number_seq
    START WITH 10001
    INCREMENT BY 1;

-- 2. Expand API Idempotency Operation Constraint (preserving all V13-V20 values)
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
        'PAY_SUPPLIER_BILL'
    ));

-- 3. Additive Composite Uniqueness on operating_expenses for Strict Vendor & Property Binding
ALTER TABLE operating_expenses DROP CONSTRAINT IF EXISTS uq_op_exp_property_id_vendor;
ALTER TABLE operating_expenses ADD CONSTRAINT uq_op_exp_property_id_vendor
    UNIQUE (property_id, id, vendor_id);

-- 4. Supplier Bill Payments Table
CREATE TABLE supplier_bill_payments (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    operating_expense_id UUID NOT NULL,
    vendor_id UUID NOT NULL,
    payment_number VARCHAR(64) NOT NULL,
    payment_method VARCHAR(32) NOT NULL,
    amount NUMERIC(18, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    payment_date DATE NOT NULL,
    accounting_date DATE NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    verification_mode VARCHAR(32) NOT NULL,
    external_reference VARCHAR(128),
    verified_at TIMESTAMPTZ NOT NULL,
    verified_by VARCHAR(100) NOT NULL,
    verification_notes VARCHAR(500) NOT NULL,
    debit_account_id UUID NOT NULL,
    credit_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    posted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,

    CONSTRAINT chk_sup_pay_method
        CHECK (payment_method IN ('CASH_PAYMENT', 'BANK_PAYMENT')),
    CONSTRAINT chk_sup_pay_amount
        CHECK (amount > 0.00),
    CONSTRAINT chk_sup_pay_currency
        CHECK (currency = 'INR'),
    CONSTRAINT chk_sup_pay_status
        CHECK (status IN ('POSTED')),
    CONSTRAINT chk_sup_pay_verification_mode
        CHECK (verification_mode IN ('PHYSICAL_CASH_ACKNOWLEDGED', 'MANUAL_STAFF_ATTESTATION')),
    CONSTRAINT chk_sup_pay_method_verification
        CHECK (
            (payment_method = 'CASH_PAYMENT'
                AND verification_mode = 'PHYSICAL_CASH_ACKNOWLEDGED')
            OR
            (payment_method = 'BANK_PAYMENT'
                AND verification_mode = 'MANUAL_STAFF_ATTESTATION'
                AND external_reference IS NOT NULL
                AND LENGTH(TRIM(external_reference)) > 0)
        ),
    CONSTRAINT chk_sup_pay_verification_notes
        CHECK (LENGTH(TRIM(verification_notes)) > 0),
    CONSTRAINT uq_sup_pay_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_sup_pay_property_number
        UNIQUE (property_id, payment_number),
    CONSTRAINT uq_sup_pay_property_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT uq_sup_pay_journal_entry
        UNIQUE (journal_entry_id),
    CONSTRAINT fk_sup_pay_property
        FOREIGN KEY (property_id)
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_sup_pay_expense_vendor
        FOREIGN KEY (property_id, operating_expense_id, vendor_id)
        REFERENCES operating_expenses(property_id, id, vendor_id) ON DELETE RESTRICT,
    CONSTRAINT fk_sup_pay_vendor
        FOREIGN KEY (property_id, vendor_id)
        REFERENCES finance_vendors(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_sup_pay_debit_account
        FOREIGN KEY (property_id, debit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_sup_pay_credit_account
        FOREIGN KEY (property_id, credit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_sup_pay_journal_entry
        FOREIGN KEY (property_id, journal_entry_id)
        REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT
);

CREATE INDEX idx_sup_pay_expense
    ON supplier_bill_payments(property_id, operating_expense_id, posted_at);
CREATE INDEX idx_sup_pay_vendor
    ON supplier_bill_payments(property_id, vendor_id, accounting_date);
CREATE INDEX idx_sup_pay_idempotency
    ON supplier_bill_payments(property_id, idempotency_key);
CREATE UNIQUE INDEX uq_sup_pay_bank_ext_ref
    ON supplier_bill_payments(property_id, LOWER(TRIM(external_reference)))
    WHERE payment_method = 'BANK_PAYMENT' AND status = 'POSTED';

-- 5. Supplier Bill Payment Immutability & V7 Journal Attribution Trigger
CREATE OR REPLACE FUNCTION fn_enforce_supplier_bill_payment_immutability()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_bill_amount NUMERIC(19, 2);
    v_existing_paid NUMERIC(19, 2);
    v_expected_credit_code VARCHAR(50);
    v_actual_debit_code VARCHAR(50);
    v_actual_credit_code VARCHAR(50);
    v_journal_line_count INTEGER;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Supplier bill payments cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Posted supplier bill payments are strictly immutable. Corrections require a reversal workflow.';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'POSTED' THEN
            RAISE EXCEPTION 'Financial integrity violation: New supplier bill payments must be created in POSTED status (attempted: %)', NEW.status;
        END IF;

        -- 1. Lock and verify source bill is a POSTED VENDOR_BILL_UNPAID in same property, vendor, currency, and AP account
        SELECT amount INTO v_bill_amount
        FROM operating_expenses
        WHERE id = NEW.operating_expense_id
          AND property_id = NEW.property_id
          AND vendor_id = NEW.vendor_id
          AND payment_type = 'VENDOR_BILL_UNPAID'
          AND status = 'POSTED'
          AND currency = NEW.currency
          AND credit_account_id = NEW.debit_account_id
        FOR UPDATE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Financial integrity violation: Source expense % must be a POSTED VENDOR_BILL_UNPAID in property %, vendor %, currency %, and matching AP account %.',
                NEW.operating_expense_id, NEW.property_id, NEW.vendor_id, NEW.currency, NEW.debit_account_id;
        END IF;

        -- 1b. Enforce database-level cumulative overpayment prevention under parent row lock
        SELECT COALESCE(SUM(amount), 0.00) INTO v_existing_paid
        FROM supplier_bill_payments
        WHERE operating_expense_id = NEW.operating_expense_id
          AND status = 'POSTED';

        IF v_existing_paid + NEW.amount > v_bill_amount THEN
            RAISE EXCEPTION 'Financial integrity violation: Cumulative posted payments (% + % = %) would exceed source bill % amount (%).',
                v_existing_paid, NEW.amount, (v_existing_paid + NEW.amount), NEW.operating_expense_id, v_bill_amount;
        END IF;

        -- 2. Verify debit account is 2010 and credit account is 1010/1020 (active & posting-enabled)
        SELECT account_code INTO v_actual_debit_code
        FROM finance_accounts
        WHERE id = NEW.debit_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_actual_debit_code IS DISTINCT FROM '2010' THEN
            RAISE EXCEPTION 'Financial integrity violation: Supplier bill payment must debit account 2010 (Accounts Payable), got %.',
                v_actual_debit_code;
        END IF;

        v_expected_credit_code := CASE NEW.payment_method
            WHEN 'CASH_PAYMENT' THEN '1010'
            WHEN 'BANK_PAYMENT' THEN '1020'
            ELSE NULL
        END;

        SELECT account_code INTO v_actual_credit_code
        FROM finance_accounts
        WHERE id = NEW.credit_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_actual_credit_code IS DISTINCT FROM v_expected_credit_code THEN
            RAISE EXCEPTION 'Financial integrity violation: Payment method % requires credit account %, got %.',
                NEW.payment_method, v_expected_credit_code, v_actual_credit_code;
        END IF;

        -- 3. Verify linked V7 journal entry is POSTED with source_type SUPPLIER_BILL_PAYMENT
        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_entries
            WHERE id = NEW.journal_entry_id
              AND property_id = NEW.property_id
              AND source_type = 'SUPPLIER_BILL_PAYMENT'
              AND source_id = NEW.id
              AND status = 'POSTED'
              AND total_amount = NEW.amount
              AND currency = NEW.currency
              AND accounting_date = NEW.accounting_date
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must belong to property %, have source_type SUPPLIER_BILL_PAYMENT, source_id %, status POSTED, total_amount %, currency %, and accounting_date %.',
                NEW.journal_entry_id, NEW.property_id, NEW.id, NEW.amount, NEW.currency, NEW.accounting_date;
        END IF;

        -- 3b. Verify exact two-line journal balance (Dr 2010 = NEW.amount, Cr 1010/1020 = NEW.amount)
        SELECT COUNT(*) INTO v_journal_line_count
        FROM finance_journal_lines
        WHERE journal_entry_id = NEW.journal_entry_id;

        IF v_journal_line_count <> 2 THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must have exactly 2 lines, got %.',
                NEW.journal_entry_id, v_journal_line_count;
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_lines
            WHERE journal_entry_id = NEW.journal_entry_id
              AND account_id = NEW.debit_account_id
              AND debit_amount = NEW.amount
              AND credit_amount = 0.00
        ) OR NOT EXISTS (
            SELECT 1 FROM finance_journal_lines
            WHERE journal_entry_id = NEW.journal_entry_id
              AND account_id = NEW.credit_account_id
              AND credit_amount = NEW.amount
              AND debit_amount = 0.00
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % lines do not match debit account % / credit account % for amount %.',
                NEW.journal_entry_id, NEW.debit_account_id, NEW.credit_account_id, NEW.amount;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_supplier_bill_payment_immutability ON supplier_bill_payments;
CREATE TRIGGER trg_enforce_supplier_bill_payment_immutability
BEFORE INSERT OR UPDATE OR DELETE ON supplier_bill_payments
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_supplier_bill_payment_immutability();

-- 6. Least-Privilege Row-Lock Helper (locks operating_expenses FOR UPDATE without granting UPDATE to pms_app)
CREATE OR REPLACE FUNCTION fn_lock_operating_expense_for_payment(
    p_property_id UUID,
    p_expense_id UUID
)
RETURNS UUID
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_id UUID;
BEGIN
    SELECT id INTO v_id
    FROM operating_expenses
    WHERE id = p_expense_id
      AND property_id = p_property_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Operating expense % not found for property %.', p_expense_id, p_property_id;
    END IF;

    RETURN v_id;
END;
$$ LANGUAGE plpgsql;

REVOKE ALL ON FUNCTION fn_lock_operating_expense_for_payment(UUID, UUID) FROM PUBLIC;

-- 7. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE supplier_bill_payment_number_seq, finance_journal_entry_number_seq TO pms_app;
GRANT SELECT, INSERT ON supplier_bill_payments TO pms_app;
GRANT SELECT, INSERT ON finance_audit_events TO pms_app;
GRANT EXECUTE ON FUNCTION fn_lock_operating_expense_for_payment(UUID, UUID) TO pms_app;
