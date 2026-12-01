-- ============================================================================
-- V20__create_operating_expenses_and_vendors.sql
-- PMS Phase 2 - Step 3.4.3.13B.8A: Operating Expenses & Unpaid Vendor Bills
-- ============================================================================

-- 1. Sequence for Operating Expense Numbering
CREATE SEQUENCE IF NOT EXISTS operating_expense_number_seq
    START WITH 10001
    INCREMENT BY 1;

-- 2. Expand API Idempotency Operation Constraint (preserving all V13-V19 values)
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
        'RECORD_OPERATING_EXPENSE'
    ));

-- 3. Explicit Property Expense Tax-Basis Policy Gate (Fail-Closed)
ALTER TABLE property_financial_settings
    ADD COLUMN IF NOT EXISTS expense_tax_policy VARCHAR(50) NOT NULL DEFAULT 'UNVERIFIED';

ALTER TABLE property_financial_settings
    DROP CONSTRAINT IF EXISTS chk_financial_settings_expense_tax_policy;

ALTER TABLE property_financial_settings
    ADD CONSTRAINT chk_financial_settings_expense_tax_policy
    CHECK (expense_tax_policy IN ('UNVERIFIED', 'GROSS_EXPENSE_ONLY', 'INPUT_GST_REQUIRES_SPLIT'));

-- 4. Seed Missing Operating Expense Accounts for All Existing Initialized Properties
INSERT INTO finance_accounts (
    property_id, account_code, account_name, account_type, account_category,
    normal_balance, is_contra, standard_mapping_code, is_system_account
)
SELECT pfs.property_id, v.account_code, v.account_name, 'EXPENSE', 'OPERATING_EXPENSE',
       'DEBIT', FALSE, v.standard_mapping_code, FALSE
FROM property_financial_settings pfs
CROSS JOIN (
    VALUES
        ('5010', 'Cleaning Supplies', 'USALI_CLEANING_SUPPLIES'),
        ('5020', 'Guest Amenities', 'USALI_GUEST_AMENITIES'),
        ('5050', 'Rent & Lease Expense', 'USALI_RENT_LEASE'),
        ('5150', 'Staff Salaries & Wages', 'USALI_SALARIES_WAGES'),
        ('5250', 'Laundry & Outsourced Housekeeping', 'USALI_LAUNDRY_SERVICES'),
        ('5350', 'Marketing & Advertising', 'USALI_MARKETING')
) AS v(account_code, account_name, standard_mapping_code)
ON CONFLICT (property_id, account_code) DO NOTHING;

-- Extend fn_initialize_property_finances in place (without modifying V7) so future properties receive all expense accounts
CREATE OR REPLACE FUNCTION fn_initialize_property_finances(
    p_property_id UUID,
    p_base_currency VARCHAR(3),
    p_fiscal_start_month SMALLINT,
    p_cutover_date DATE
) RETURNS VOID
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_start_year INT;
    v_start_month INT;
    v_period_number SMALLINT;
    v_fiscal_year INT;
    v_period_end DATE;
    v_period_name VARCHAR(100);
BEGIN
    IF NOT EXISTS (SELECT 1 FROM properties WHERE id = p_property_id) THEN
        RAISE EXCEPTION 'Financial integrity violation: Property UUID % does not exist in properties table', p_property_id;
    END IF;

    IF p_fiscal_start_month < 1 OR p_fiscal_start_month > 12 THEN
        RAISE EXCEPTION 'Financial integrity violation: Invalid fiscal start month % (must be between 1 and 12)', p_fiscal_start_month;
    END IF;

    IF EXTRACT(DAY FROM p_cutover_date) <> 1 THEN
        RAISE EXCEPTION 'Financial integrity violation: Cutover date % must be the first day of the calendar month (day 1)', p_cutover_date;
    END IF;

    v_start_year := EXTRACT(YEAR FROM p_cutover_date)::INT;
    v_start_month := EXTRACT(MONTH FROM p_cutover_date)::INT;

    IF v_start_month >= p_fiscal_start_month THEN
        v_period_number := (v_start_month - p_fiscal_start_month + 1)::SMALLINT;
        v_fiscal_year := v_start_year;
    ELSE
        v_period_number := (v_start_month + 12 - p_fiscal_start_month + 1)::SMALLINT;
        v_fiscal_year := v_start_year - 1;
    END IF;

    v_period_end := (p_cutover_date + INTERVAL '1 month - 1 day')::DATE;
    v_period_name := 'FY' || v_fiscal_year || '-M' || LPAD(v_period_number::TEXT, 2, '0') || ' (' || TO_CHAR(p_cutover_date, 'Mon YYYY') || ')';

    INSERT INTO property_financial_settings (
        property_id, fiscal_year_start_month, fiscal_year_start_day, base_currency, accounting_method
    ) VALUES (
        p_property_id, p_fiscal_start_month, 1, p_base_currency, 'ACCRUAL'
    ) ON CONFLICT (property_id) DO NOTHING;

    INSERT INTO finance_accounting_periods (
        property_id, period_name, fiscal_year, period_number, start_date, end_date, status
    ) VALUES (
        p_property_id, v_period_name, v_fiscal_year, v_period_number, p_cutover_date, v_period_end, 'OPEN'
    ) ON CONFLICT DO NOTHING;

    INSERT INTO finance_accounts (
        property_id, account_code, account_name, account_type, account_category, normal_balance, is_contra, standard_mapping_code, is_system_account
    ) VALUES
        (p_property_id, '1010', 'Cash on Hand', 'ASSET', 'CASH_AND_EQUIVALENTS', 'DEBIT', FALSE, 'USALI_CASH', TRUE),
        (p_property_id, '1020', 'Operating Bank Account', 'ASSET', 'BANK', 'DEBIT', FALSE, 'USALI_BANK_MAIN', TRUE),
        (p_property_id, '1030', 'Payment Gateway Clearing (Razorpay)', 'ASSET', 'CLEARING', 'DEBIT', FALSE, 'USALI_CLEARING', TRUE),
        (p_property_id, '1100', 'Guest Ledger / Accounts Receivable', 'ASSET', 'ACCOUNTS_RECEIVABLE', 'DEBIT', FALSE, 'USALI_GUEST_AR', TRUE),
        (p_property_id, '2010', 'Accounts Payable / Trade Vendors', 'LIABILITY', 'CURRENT_LIABILITY', 'CREDIT', FALSE, 'USALI_AP', TRUE),
        (p_property_id, '2100', 'Advance Guest Deposits / Unearned Revenue', 'LIABILITY', 'ADVANCE_DEPOSITS', 'CREDIT', FALSE, 'USALI_ADV_DEPOSIT', TRUE),
        (p_property_id, '2150', 'PG Security Deposits Held', 'LIABILITY', 'DEPOSIT_LIABILITY', 'CREDIT', FALSE, 'USALI_SECURITY_DEPOSIT', TRUE),
        (p_property_id, '2200', 'GST Output Tax Payable', 'LIABILITY', 'TAX_PAYABLE', 'CREDIT', FALSE, 'TAX_GST_PAYABLE', TRUE),
        (p_property_id, '3010', 'Owners Capital / Invested Equity', 'EQUITY', 'OWNERS_EQUITY', 'CREDIT', FALSE, 'USALI_OWNER_EQUITY', FALSE),
        (p_property_id, '3020', 'Retained Earnings', 'EQUITY', 'RETAINED_EARNINGS', 'CREDIT', FALSE, 'USALI_RETAINED_EARNINGS', TRUE),
        (p_property_id, '3099', 'Opening Balance Equity / Cutover Suspense', 'EQUITY', 'TRANSITIONAL_EQUITY', 'CREDIT', FALSE, 'USALI_OPENING_EQUITY', TRUE),
        (p_property_id, '4000', 'Homestay Room Revenue', 'REVENUE', 'OPERATING_REVENUE', 'CREDIT', FALSE, 'USALI_ROOM_REV', TRUE),
        (p_property_id, '4100', 'Monthly PG Room Revenue', 'REVENUE', 'OPERATING_REVENUE', 'CREDIT', FALSE, 'USALI_PG_REV', TRUE),
        (p_property_id, '4200', 'Food and Beverage Revenue', 'REVENUE', 'OPERATING_REVENUE', 'CREDIT', FALSE, 'USALI_FB_REV', FALSE),
        (p_property_id, '4300', 'Extra Services & Laundry Revenue', 'REVENUE', 'OPERATING_REVENUE', 'CREDIT', FALSE, 'USALI_OTHER_REV', FALSE),
        (p_property_id, '4900', 'Discounts and Guest Allowances', 'REVENUE', 'CONTRA_REVENUE', 'DEBIT', TRUE, 'USALI_DISCOUNTS', FALSE),
        (p_property_id, '5000', 'Homestay Operating Supplies & Amenities', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_OPER_EXPENSE', FALSE),
        (p_property_id, '5010', 'Cleaning Supplies', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_CLEANING_SUPPLIES', FALSE),
        (p_property_id, '5020', 'Guest Amenities', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_GUEST_AMENITIES', FALSE),
        (p_property_id, '5050', 'Rent & Lease Expense', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_RENT_LEASE', FALSE),
        (p_property_id, '5100', 'Utilities (Electricity, Water, Wi-Fi)', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_UTILITIES', FALSE),
        (p_property_id, '5150', 'Staff Salaries & Wages', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_SALARIES_WAGES', FALSE),
        (p_property_id, '5200', 'Maintenance & Repairs', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_MAINTENANCE', FALSE),
        (p_property_id, '5250', 'Laundry & Outsourced Housekeeping', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_LAUNDRY_SERVICES', FALSE),
        (p_property_id, '5300', 'Payment Gateway & Platform Commission Fees', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_COMMISSION_FEES', FALSE),
        (p_property_id, '5350', 'Marketing & Advertising', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_MARKETING', FALSE)
    ON CONFLICT (property_id, account_code) DO NOTHING;
END;
$$ LANGUAGE plpgsql;

REVOKE ALL ON FUNCTION fn_initialize_property_finances(UUID, VARCHAR, SMALLINT, DATE) FROM PUBLIC;

-- 5. Property-Scoped Vendor Registry
CREATE TABLE finance_vendors (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    vendor_name VARCHAR(150) NOT NULL,
    contact_email VARCHAR(150),
    contact_phone VARCHAR(32),
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100) NOT NULL,

    CONSTRAINT fk_finance_vendors_property
        FOREIGN KEY (property_id) REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT uq_finance_vendors_property_id
        UNIQUE (property_id, id),
    CONSTRAINT chk_finance_vendors_name_non_blank
        CHECK (LENGTH(TRIM(vendor_name)) > 0)
);

CREATE INDEX idx_finance_vendors_property_active
    ON finance_vendors(property_id, is_active);

CREATE OR REPLACE FUNCTION fn_enforce_finance_vendor_integrity()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    IF TG_OP = 'DELETE' THEN
        IF EXISTS (
            SELECT 1 FROM operating_expenses
            WHERE vendor_id = OLD.id
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Vendor % (%) has posted expenses and cannot be deleted.',
                OLD.vendor_name, OLD.id;
        END IF;
        RAISE EXCEPTION 'Financial integrity violation: Finance vendors cannot be hard-deleted; deactivate the vendor instead.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF NEW.id <> OLD.id
           OR NEW.property_id <> OLD.property_id
           OR NEW.created_at <> OLD.created_at
           OR NEW.created_by <> OLD.created_by THEN
            RAISE EXCEPTION 'Financial integrity violation: Vendor identity anchor fields are immutable.';
        END IF;

        IF NEW.vendor_name <> OLD.vendor_name AND EXISTS (
            SELECT 1 FROM operating_expenses
            WHERE vendor_id = OLD.id AND status = 'POSTED'
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Cannot rename vendor % (%) because posted expenses exist.',
                OLD.vendor_name, OLD.id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_finance_vendor_integrity ON finance_vendors;
CREATE TRIGGER trg_enforce_finance_vendor_integrity
BEFORE UPDATE OR DELETE ON finance_vendors
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_finance_vendor_integrity();

-- 6. Operating Expenses Table
CREATE TABLE operating_expenses (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    vendor_id UUID,
    expense_number VARCHAR(64) NOT NULL,
    expense_category VARCHAR(64) NOT NULL,
    payment_type VARCHAR(32) NOT NULL,
    settlement_status VARCHAR(32) NOT NULL,
    description VARCHAR(500) NOT NULL,
    vendor_invoice_number VARCHAR(128),
    evidence_reference VARCHAR(500) NOT NULL,
    expense_date DATE NOT NULL,
    accounting_date DATE NOT NULL,
    amount NUMERIC(18, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    classification_decision VARCHAR(64) NOT NULL DEFAULT 'STANDARD_OPERATING_EXPENSE',
    classification_rationale VARCHAR(500),
    classified_by VARCHAR(100) NOT NULL,
    expense_account_id UUID NOT NULL,
    credit_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    posted_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(100) NOT NULL,

    CONSTRAINT chk_op_exp_category
        CHECK (expense_category IN (
            'RENT_LEASE',
            'UTILITIES',
            'SALARIES_WAGES',
            'CLEANING_SUPPLIES',
            'GUEST_AMENITIES',
            'MAINTENANCE_REPAIRS',
            'MARKETING_ADVERTISING',
            'LAUNDRY_HOUSEKEEPING',
            'OTA_PAYMENT_COMMISSIONS',
            'GENERAL_OPERATING_SUPPLIES'
        )),
    CONSTRAINT chk_op_exp_payment_type
        CHECK (payment_type IN ('CASH_PAID', 'BANK_PAID', 'VENDOR_BILL_UNPAID')),
    CONSTRAINT chk_op_exp_settlement_status
        CHECK (
            (payment_type IN ('CASH_PAID', 'BANK_PAID') AND settlement_status = 'PAID')
            OR
            (payment_type = 'VENDOR_BILL_UNPAID' AND settlement_status = 'UNPAID')
        ),
    CONSTRAINT chk_op_exp_vendor_bill_req
        CHECK (
            payment_type <> 'VENDOR_BILL_UNPAID'
            OR (vendor_id IS NOT NULL
                AND vendor_invoice_number IS NOT NULL
                AND LENGTH(TRIM(vendor_invoice_number)) > 0)
        ),
    CONSTRAINT chk_op_exp_desc_non_blank
        CHECK (LENGTH(TRIM(description)) > 0),
    CONSTRAINT chk_op_exp_evidence_non_blank
        CHECK (LENGTH(TRIM(evidence_reference)) > 0),
    CONSTRAINT chk_op_exp_amount
        CHECK (amount > 0.00),
    CONSTRAINT chk_op_exp_currency
        CHECK (currency = 'INR'),
    CONSTRAINT chk_op_exp_status
        CHECK (status IN ('POSTED')),
    CONSTRAINT chk_op_exp_classification_decision
        CHECK (classification_decision IN ('STANDARD_OPERATING_EXPENSE', 'AUTHORIZED_NON_CAPITAL_REPAIR_OR_CONSUMABLE')),
    CONSTRAINT chk_op_exp_classification_rationale
        CHECK (
            classification_decision = 'STANDARD_OPERATING_EXPENSE'
            OR (classification_rationale IS NOT NULL AND LENGTH(TRIM(classification_rationale)) > 0)
        ),
    CONSTRAINT uq_op_exp_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_op_exp_property_number
        UNIQUE (property_id, expense_number),
    CONSTRAINT uq_op_exp_property_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT uq_op_exp_journal_entry
        UNIQUE (journal_entry_id),
    CONSTRAINT fk_op_exp_property
        FOREIGN KEY (property_id)
        REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_op_exp_vendor
        FOREIGN KEY (property_id, vendor_id)
        REFERENCES finance_vendors(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_op_exp_expense_account
        FOREIGN KEY (property_id, expense_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_op_exp_credit_account
        FOREIGN KEY (property_id, credit_account_id)
        REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_op_exp_journal_entry
        FOREIGN KEY (property_id, journal_entry_id)
        REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT
);

CREATE INDEX idx_op_exp_property_dates
    ON operating_expenses(property_id, accounting_date, posted_at);
CREATE INDEX idx_op_exp_property_vendor
    ON operating_expenses(property_id, vendor_id, accounting_date);
CREATE INDEX idx_op_exp_idempotency
    ON operating_expenses(property_id, idempotency_key);
CREATE UNIQUE INDEX uq_op_exp_vendor_invoice
    ON operating_expenses(property_id, vendor_id, LOWER(TRIM(vendor_invoice_number)))
    WHERE vendor_id IS NOT NULL
      AND vendor_invoice_number IS NOT NULL
      AND LENGTH(TRIM(vendor_invoice_number)) > 0
      AND status = 'POSTED';

-- 7. Operating Expense Immutability & V7 Journal Attribution Trigger
CREATE OR REPLACE FUNCTION fn_enforce_operating_expense_immutability()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_expected_credit_code VARCHAR(50);
    v_actual_credit_code VARCHAR(50);
    v_exp_account_type VARCHAR(20);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Operating expenses cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Posted operating expenses are strictly immutable. Corrections require a reversal workflow.';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'POSTED' THEN
            RAISE EXCEPTION 'Financial integrity violation: New operating expenses must be created in POSTED status (attempted: %)', NEW.status;
        END IF;

        IF NEW.vendor_id IS NOT NULL THEN
            IF NOT EXISTS (
                SELECT 1 FROM finance_vendors
                WHERE id = NEW.vendor_id
                  AND property_id = NEW.property_id
                  AND is_active = TRUE
            ) THEN
                RAISE EXCEPTION 'Financial integrity violation: Vendor % must exist, belong to property %, and be active.',
                    NEW.vendor_id, NEW.property_id;
            END IF;
        END IF;

        SELECT account_type INTO v_exp_account_type
        FROM finance_accounts
        WHERE id = NEW.expense_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_exp_account_type IS DISTINCT FROM 'EXPENSE' THEN
            RAISE EXCEPTION 'Financial integrity violation: Expense account % must be an active posting EXPENSE account for property %.',
                NEW.expense_account_id, NEW.property_id;
        END IF;

        v_expected_credit_code := CASE NEW.payment_type
            WHEN 'CASH_PAID' THEN '1010'
            WHEN 'BANK_PAID' THEN '1020'
            WHEN 'VENDOR_BILL_UNPAID' THEN '2010'
            ELSE NULL
        END;

        SELECT account_code INTO v_actual_credit_code
        FROM finance_accounts
        WHERE id = NEW.credit_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_actual_credit_code IS DISTINCT FROM v_expected_credit_code THEN
            RAISE EXCEPTION 'Financial integrity violation: Payment type % requires credit account %, got %.',
                NEW.payment_type, v_expected_credit_code, v_actual_credit_code;
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_entries
            WHERE id = NEW.journal_entry_id
              AND property_id = NEW.property_id
              AND source_type = 'OPERATING_EXPENSE'
              AND source_id = NEW.id
              AND status = 'POSTED'
              AND total_amount = NEW.amount
              AND currency = NEW.currency
              AND accounting_date = NEW.accounting_date
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must belong to property %, have source_type OPERATING_EXPENSE, source_id %, status POSTED, total_amount %, currency %, and accounting_date %.',
                NEW.journal_entry_id, NEW.property_id, NEW.id, NEW.amount, NEW.currency, NEW.accounting_date;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_operating_expense_immutability ON operating_expenses;
CREATE TRIGGER trg_enforce_operating_expense_immutability
BEFORE INSERT OR UPDATE OR DELETE ON operating_expenses
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_operating_expense_immutability();

-- 8. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE operating_expense_number_seq, finance_journal_entry_number_seq TO pms_app;
GRANT SELECT, INSERT, UPDATE ON finance_vendors TO pms_app;
GRANT SELECT, INSERT ON operating_expenses TO pms_app;
GRANT SELECT, INSERT ON finance_audit_events TO pms_app;
