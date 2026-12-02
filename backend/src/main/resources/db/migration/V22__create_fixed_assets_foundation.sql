-- ============================================================================
-- V22__create_fixed_assets_foundation.sql
-- PMS Phase 2 - Step 3.4.3.13B.10B: Fixed Assets Foundation (Cash/Bank Acquisitions)
-- ============================================================================

-- 1. Sequence for Fixed Asset Code Numbering
CREATE SEQUENCE IF NOT EXISTS fixed_asset_number_seq
    START WITH 10001
    INCREMENT BY 1;

-- 2. Expand API Idempotency Operation Constraint (preserving all V13-V21 values)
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
        'PAY_SUPPLIER_BILL',
        'APPROVE_FIXED_ASSET_POLICY',
        'REGISTER_FIXED_ASSET'
    ));

-- 3. Additive Composite Uniqueness on rooms for Property-Scoped Operational Room Binding (only if absent)
DO $$
BEGIN
    IF NOT EXISTS (
        SELECT 1 FROM pg_constraint
        WHERE conname = 'uq_rooms_property_id'
          AND conrelid = 'rooms'::regclass
    ) THEN
        ALTER TABLE rooms ADD CONSTRAINT uq_rooms_property_id
            UNIQUE (property_id, id);
    END IF;
END $$;

-- 4. Backfill Fixed Asset & Depreciation Accounts into All Initialized Properties (Idempotent)
INSERT INTO finance_accounts (
    property_id, account_code, account_name, account_type, account_category,
    normal_balance, is_contra, standard_mapping_code, is_system_account
)
SELECT
    pfs.property_id,
    v.account_code,
    v.account_name,
    v.account_type,
    v.account_category,
    v.normal_balance,
    v.is_contra,
    v.standard_mapping_code,
    TRUE
FROM property_financial_settings pfs
CROSS JOIN (
    VALUES
        ('1510', 'Furniture & Fixtures', 'ASSET', 'FIXED_ASSET', 'DEBIT', FALSE, 'USALI_FIXED_ASSET_FURNITURE'),
        ('1520', 'Appliances & Equipment', 'ASSET', 'FIXED_ASSET', 'DEBIT', FALSE, 'USALI_FIXED_ASSET_APPLIANCES'),
        ('1530', 'Computers & IT Equipment', 'ASSET', 'FIXED_ASSET', 'DEBIT', FALSE, 'USALI_FIXED_ASSET_IT'),
        ('1590', 'Accumulated Depreciation', 'ASSET', 'CONTRA_ASSET', 'CREDIT', TRUE, 'USALI_ACCUM_DEPRECIATION'),
        ('5400', 'Depreciation Expense', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_DEPRECIATION_EXPENSE')
) AS v(account_code, account_name, account_type, account_category, normal_balance, is_contra, standard_mapping_code)
ON CONFLICT (property_id, account_code) DO NOTHING;

-- 5. Extend fn_initialize_property_finances in place (preserving signature, SECURITY DEFINER, search_path, and all V7-V20 accounts)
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
        (p_property_id, '1510', 'Furniture & Fixtures', 'ASSET', 'FIXED_ASSET', 'DEBIT', FALSE, 'USALI_FIXED_ASSET_FURNITURE', TRUE),
        (p_property_id, '1520', 'Appliances & Equipment', 'ASSET', 'FIXED_ASSET', 'DEBIT', FALSE, 'USALI_FIXED_ASSET_APPLIANCES', TRUE),
        (p_property_id, '1530', 'Computers & IT Equipment', 'ASSET', 'FIXED_ASSET', 'DEBIT', FALSE, 'USALI_FIXED_ASSET_IT', TRUE),
        (p_property_id, '1590', 'Accumulated Depreciation', 'ASSET', 'CONTRA_ASSET', 'CREDIT', TRUE, 'USALI_ACCUM_DEPRECIATION', TRUE),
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
        (p_property_id, '5350', 'Marketing & Advertising', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_MARKETING', FALSE),
        (p_property_id, '5400', 'Depreciation Expense', 'EXPENSE', 'OPERATING_EXPENSE', 'DEBIT', FALSE, 'USALI_DEPRECIATION_EXPENSE', TRUE)
    ON CONFLICT (property_id, account_code) DO NOTHING;
END;
$$ LANGUAGE plpgsql;

REVOKE ALL ON FUNCTION fn_initialize_property_finances(UUID, VARCHAR, SMALLINT, DATE) FROM PUBLIC;

-- 6. Append-Only, Versioned Property Asset Capitalization & Tax-Basis Policies
CREATE TABLE property_asset_policies (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    policy_version INTEGER NOT NULL,
    capitalization_status VARCHAR(40) NOT NULL DEFAULT 'UNVERIFIED',
    tax_basis_status VARCHAR(40) NOT NULL DEFAULT 'UNVERIFIED',
    capitalization_threshold_amount NUMERIC(19, 2),
    capitalization_rule_summary TEXT NOT NULL,
    repairs_vs_capital_policy TEXT NOT NULL,
    in_service_date_policy TEXT NOT NULL,
    salvage_value_policy TEXT NOT NULL,
    default_depreciation_method VARCHAR(32) NOT NULL,
    category_useful_lives_json JSONB NOT NULL,
    supporting_policy_reference VARCHAR(255) NOT NULL,
    effective_date DATE NOT NULL,
    approved_by VARCHAR(255) NOT NULL,
    approved_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_asset_policy_property
        FOREIGN KEY (property_id) REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT uq_asset_policy_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_asset_policy_property_version
        UNIQUE (property_id, policy_version),
    CONSTRAINT uq_asset_policy_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT chk_asset_policy_version
        CHECK (policy_version >= 1),
    CONSTRAINT chk_asset_policy_cap_status
        CHECK (capitalization_status IN ('UNVERIFIED', 'APPROVED')),
    CONSTRAINT chk_asset_policy_tax_status
        CHECK (tax_basis_status IN ('UNVERIFIED', 'GROSS_CAPITALIZATION_APPROVED', 'INPUT_TAX_SPLIT_REQUIRED')),
    CONSTRAINT chk_asset_policy_threshold
        CHECK (capitalization_threshold_amount IS NULL OR capitalization_threshold_amount >= 0),
    CONSTRAINT chk_asset_policy_depr_method
        CHECK (default_depreciation_method IN ('STRAIGHT_LINE', 'WDV')),
    CONSTRAINT chk_asset_policy_non_blank
        CHECK (
            LENGTH(TRIM(capitalization_rule_summary)) > 0
            AND LENGTH(TRIM(repairs_vs_capital_policy)) > 0
            AND LENGTH(TRIM(in_service_date_policy)) > 0
            AND LENGTH(TRIM(salvage_value_policy)) > 0
            AND LENGTH(TRIM(supporting_policy_reference)) > 0
            AND LENGTH(TRIM(approved_by)) > 0
        )
);

CREATE INDEX idx_asset_policy_property_version
    ON property_asset_policies(property_id, policy_version DESC);

CREATE OR REPLACE FUNCTION fn_enforce_property_asset_policy_immutability()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_expected_version INTEGER;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Property asset policies are append-only and cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Property asset policies are strictly immutable. Publish a new policy version instead.';
    END IF;

    IF TG_OP = 'INSERT' THEN
        PERFORM 1 FROM properties WHERE id = NEW.property_id FOR UPDATE;
        SELECT COALESCE(MAX(policy_version), 0) + 1 INTO v_expected_version
        FROM property_asset_policies
        WHERE property_id = NEW.property_id;

        IF NEW.policy_version <> v_expected_version THEN
            RAISE EXCEPTION 'Financial integrity violation: Next policy_version for property % must be %, got %.',
                NEW.property_id, v_expected_version, NEW.policy_version;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_property_asset_policy_immutability ON property_asset_policies;
CREATE TRIGGER trg_enforce_property_asset_policy_immutability
BEFORE INSERT OR UPDATE OR DELETE ON property_asset_policies
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_property_asset_policy_immutability();

-- 7. Property-Scoped Fixed Asset Register
CREATE TABLE fixed_assets (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    asset_code VARCHAR(64) NOT NULL,
    asset_name VARCHAR(150) NOT NULL,
    asset_category VARCHAR(50) NOT NULL,
    description TEXT NOT NULL,
    acquisition_method VARCHAR(32) NOT NULL,
    acquisition_date DATE NOT NULL,
    in_service_date DATE NOT NULL,
    accounting_date DATE NOT NULL,
    acquisition_cost NUMERIC(19, 2) NOT NULL,
    salvage_value NUMERIC(19, 2) NOT NULL DEFAULT 0.00,
    useful_life_months INTEGER NOT NULL,
    depreciation_method VARCHAR(32) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    vendor_id UUID,
    policy_id UUID NOT NULL,
    policy_version INTEGER NOT NULL,
    asset_account_id UUID NOT NULL,
    payment_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    verification_mode VARCHAR(40) NOT NULL,
    external_reference VARCHAR(128),
    evidence_reference VARCHAR(255) NOT NULL,
    verification_notes VARCHAR(500) NOT NULL,
    verified_at TIMESTAMPTZ NOT NULL,
    verified_by VARCHAR(255) NOT NULL,
    posted_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(255) NOT NULL,
    room_id UUID,
    location_label VARCHAR(120),
    operational_status VARCHAR(32) NOT NULL DEFAULT 'IN_SERVICE',
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,

    CONSTRAINT fk_fixed_assets_property
        FOREIGN KEY (property_id) REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT uq_fixed_assets_property_code
        UNIQUE (property_id, asset_code),
    CONSTRAINT uq_fixed_assets_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_fixed_assets_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT fk_fixed_assets_vendor
        FOREIGN KEY (property_id, vendor_id) REFERENCES finance_vendors(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_fixed_assets_policy
        FOREIGN KEY (property_id, policy_id) REFERENCES property_asset_policies(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_fixed_assets_asset_account
        FOREIGN KEY (property_id, asset_account_id) REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_fixed_assets_payment_account
        FOREIGN KEY (property_id, payment_account_id) REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_fixed_assets_journal_entry
        FOREIGN KEY (property_id, journal_entry_id) REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_fixed_assets_room
        FOREIGN KEY (property_id, room_id) REFERENCES rooms(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT chk_fixed_assets_category
        CHECK (asset_category IN (
            'FURNITURE_AND_FIXTURES',
            'BEDS_AND_MATTRESSES',
            'AIR_CONDITIONERS',
            'WASHING_MACHINES',
            'REFRIGERATORS',
            'KITCHEN_EQUIPMENT',
            'COMPUTERS_AND_IT',
            'OTHER_EQUIPMENT'
        )),
    CONSTRAINT chk_fixed_assets_acq_method
        CHECK (acquisition_method IN ('CASH_PURCHASE', 'BANK_PURCHASE')),
    CONSTRAINT chk_fixed_assets_cost
        CHECK (acquisition_cost > 0),
    CONSTRAINT chk_fixed_assets_salvage
        CHECK (salvage_value >= 0 AND salvage_value < acquisition_cost),
    CONSTRAINT chk_fixed_assets_useful_life
        CHECK (useful_life_months > 0),
    CONSTRAINT chk_fixed_assets_depr_method
        CHECK (depreciation_method IN ('STRAIGHT_LINE', 'WDV')),
    CONSTRAINT chk_fixed_assets_currency
        CHECK (currency = 'INR'),
    CONSTRAINT chk_fixed_assets_status
        CHECK (status = 'POSTED'),
    CONSTRAINT chk_fixed_assets_verification_mode
        CHECK (verification_mode IN ('PHYSICAL_CASH_ACKNOWLEDGED', 'MANUAL_STAFF_ATTESTATION')),
    CONSTRAINT chk_fixed_assets_operational_status
        CHECK (operational_status IN ('IN_SERVICE', 'IDLE', 'UNDER_MAINTENANCE')),
    CONSTRAINT chk_fixed_assets_dates
        CHECK (in_service_date >= acquisition_date),
    CONSTRAINT chk_fixed_assets_non_blank
        CHECK (
            LENGTH(TRIM(asset_name)) > 0
            AND LENGTH(TRIM(description)) > 0
            AND LENGTH(TRIM(evidence_reference)) > 0
            AND LENGTH(TRIM(verification_notes)) > 0
        )
);

CREATE INDEX idx_fixed_assets_property_category
    ON fixed_assets(property_id, asset_category, acquisition_date);
CREATE INDEX idx_fixed_assets_room
    ON fixed_assets(property_id, room_id);
CREATE UNIQUE INDEX uq_fixed_asset_bank_ext_ref
    ON fixed_assets(property_id, LOWER(TRIM(external_reference)))
    WHERE acquisition_method = 'BANK_PURCHASE' AND status = 'POSTED';

-- 8. Fixed Asset Financial Immutability & V7 Journal Integrity Trigger
CREATE OR REPLACE FUNCTION fn_enforce_fixed_asset_integrity()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_policy RECORD;
    v_expected_policy_id UUID;
    v_tax_settings RECORD;
    v_expected_asset_code VARCHAR(50);
    v_actual_asset_code VARCHAR(50);
    v_expected_pay_code VARCHAR(50);
    v_actual_pay_code VARCHAR(50);
    v_journal_line_count INTEGER;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Fixed asset records cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF NEW.id IS DISTINCT FROM OLD.id
           OR NEW.property_id IS DISTINCT FROM OLD.property_id
           OR NEW.asset_code IS DISTINCT FROM OLD.asset_code
           OR NEW.asset_category IS DISTINCT FROM OLD.asset_category
           OR NEW.acquisition_method IS DISTINCT FROM OLD.acquisition_method
           OR NEW.acquisition_date IS DISTINCT FROM OLD.acquisition_date
           OR NEW.in_service_date IS DISTINCT FROM OLD.in_service_date
           OR NEW.accounting_date IS DISTINCT FROM OLD.accounting_date
           OR NEW.acquisition_cost IS DISTINCT FROM OLD.acquisition_cost
           OR NEW.salvage_value IS DISTINCT FROM OLD.salvage_value
           OR NEW.useful_life_months IS DISTINCT FROM OLD.useful_life_months
           OR NEW.depreciation_method IS DISTINCT FROM OLD.depreciation_method
           OR NEW.currency IS DISTINCT FROM OLD.currency
           OR NEW.vendor_id IS DISTINCT FROM OLD.vendor_id
           OR NEW.policy_id IS DISTINCT FROM OLD.policy_id
           OR NEW.policy_version IS DISTINCT FROM OLD.policy_version
           OR NEW.asset_account_id IS DISTINCT FROM OLD.asset_account_id
           OR NEW.payment_account_id IS DISTINCT FROM OLD.payment_account_id
           OR NEW.journal_entry_id IS DISTINCT FROM OLD.journal_entry_id
           OR NEW.status IS DISTINCT FROM OLD.status
           OR NEW.verification_mode IS DISTINCT FROM OLD.verification_mode
           OR NEW.external_reference IS DISTINCT FROM OLD.external_reference
           OR NEW.evidence_reference IS DISTINCT FROM OLD.evidence_reference
           OR NEW.verification_notes IS DISTINCT FROM OLD.verification_notes
           OR NEW.verified_at IS DISTINCT FROM OLD.verified_at
           OR NEW.verified_by IS DISTINCT FROM OLD.verified_by
           OR NEW.posted_at IS DISTINCT FROM OLD.posted_at
           OR NEW.created_at IS DISTINCT FROM OLD.created_at
           OR NEW.created_by IS DISTINCT FROM OLD.created_by
           OR NEW.idempotency_key IS DISTINCT FROM OLD.idempotency_key
           OR NEW.request_fingerprint IS DISTINCT FROM OLD.request_fingerprint THEN
            RAISE EXCEPTION 'Financial integrity violation: Immutable financial, policy, verification, or identity fields on fixed_assets cannot be modified.';
        END IF;

        RETURN NEW;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'POSTED' THEN
            RAISE EXCEPTION 'Financial integrity violation: New fixed assets must be created in POSTED status.';
        END IF;

        -- 1. Verify approved capitalization & tax-basis policy for the property and policy-to-asset consistency
        SELECT policy_version, capitalization_status, tax_basis_status,
               capitalization_threshold_amount, default_depreciation_method,
               category_useful_lives_json, effective_date
        INTO v_policy
        FROM property_asset_policies
        WHERE id = NEW.policy_id
          AND property_id = NEW.property_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Financial integrity violation: Asset policy % not found for property %.',
                NEW.policy_id, NEW.property_id;
        END IF;

        IF v_policy.policy_version <> NEW.policy_version
           OR v_policy.capitalization_status <> 'APPROVED'
           OR v_policy.tax_basis_status <> 'GROSS_CAPITALIZATION_APPROVED' THEN
            RAISE EXCEPTION 'Financial integrity violation: Policy % (version %) is not approved for gross asset capitalization (cap=%, tax=%).',
                NEW.policy_id, v_policy.policy_version, v_policy.capitalization_status, v_policy.tax_basis_status;
        END IF;

        IF v_policy.effective_date > NEW.accounting_date THEN
            RAISE EXCEPTION 'Financial integrity violation: Policy % effective_date (%) is after asset accounting_date (%).',
                NEW.policy_id, v_policy.effective_date, NEW.accounting_date;
        END IF;

        -- 1b. Enforce latest applicable policy version (effective_date <= accounting_date, highest policy_version)
        SELECT id INTO v_expected_policy_id
        FROM property_asset_policies
        WHERE property_id = NEW.property_id
          AND effective_date <= NEW.accounting_date
        ORDER BY policy_version DESC
        LIMIT 1;

        IF v_expected_policy_id IS NULL OR NEW.policy_id IS DISTINCT FROM v_expected_policy_id THEN
            RAISE EXCEPTION 'Financial integrity violation: Asset policy % is not the latest applicable policy (%) for property % on accounting_date %.',
                NEW.policy_id, v_expected_policy_id, NEW.property_id, NEW.accounting_date;
        END IF;

        -- 1c. Enforce database-level tax-registration cross-check against property_financial_settings
        SELECT is_tax_enabled, tax_id_number
        INTO v_tax_settings
        FROM property_financial_settings
        WHERE property_id = NEW.property_id;

        IF FOUND AND (v_tax_settings.is_tax_enabled IS TRUE
                      OR (v_tax_settings.tax_id_number IS NOT NULL AND LENGTH(TRIM(v_tax_settings.tax_id_number)) > 0)) THEN
            RAISE EXCEPTION 'Financial integrity violation: Tax calculation is enabled or tax_id_number is registered for property %; gross asset capitalization is blocked without input-tax splitting.',
                NEW.property_id;
        END IF;

        IF v_policy.capitalization_threshold_amount IS NOT NULL
           AND NEW.acquisition_cost < v_policy.capitalization_threshold_amount THEN
            RAISE EXCEPTION 'Financial integrity violation: Acquisition cost (%) is below approved policy threshold (%).',
                NEW.acquisition_cost, v_policy.capitalization_threshold_amount;
        END IF;

        IF NEW.depreciation_method IS DISTINCT FROM v_policy.default_depreciation_method THEN
            RAISE EXCEPTION 'Financial integrity violation: Asset depreciation_method (%) does not match approved policy method (%).',
                NEW.depreciation_method, v_policy.default_depreciation_method;
        END IF;

        IF NOT (v_policy.category_useful_lives_json ? NEW.asset_category)
           OR (v_policy.category_useful_lives_json ->> NEW.asset_category)::INTEGER IS DISTINCT FROM NEW.useful_life_months THEN
            RAISE EXCEPTION 'Financial integrity violation: Asset useful_life_months (%) does not match approved policy useful life for category %.',
                NEW.useful_life_months, NEW.asset_category;
        END IF;

        -- 2. Verify category -> GL fixed asset account mapping
        v_expected_asset_code := CASE NEW.asset_category
            WHEN 'FURNITURE_AND_FIXTURES' THEN '1510'
            WHEN 'BEDS_AND_MATTRESSES' THEN '1510'
            WHEN 'AIR_CONDITIONERS' THEN '1520'
            WHEN 'WASHING_MACHINES' THEN '1520'
            WHEN 'REFRIGERATORS' THEN '1520'
            WHEN 'KITCHEN_EQUIPMENT' THEN '1520'
            WHEN 'OTHER_EQUIPMENT' THEN '1520'
            WHEN 'COMPUTERS_AND_IT' THEN '1530'
            ELSE NULL
        END;

        SELECT account_code INTO v_actual_asset_code
        FROM finance_accounts
        WHERE id = NEW.asset_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_actual_asset_code IS DISTINCT FROM v_expected_asset_code THEN
            RAISE EXCEPTION 'Financial integrity violation: Asset category % requires account %, got %.',
                NEW.asset_category, v_expected_asset_code, v_actual_asset_code;
        END IF;

        -- 3. Verify payment method -> 1010/1020 account mapping
        v_expected_pay_code := CASE NEW.acquisition_method
            WHEN 'CASH_PURCHASE' THEN '1010'
            WHEN 'BANK_PURCHASE' THEN '1020'
            ELSE NULL
        END;

        SELECT account_code INTO v_actual_pay_code
        FROM finance_accounts
        WHERE id = NEW.payment_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_actual_pay_code IS DISTINCT FROM v_expected_pay_code THEN
            RAISE EXCEPTION 'Financial integrity violation: Acquisition method % requires payment account %, got %.',
                NEW.acquisition_method, v_expected_pay_code, v_actual_pay_code;
        END IF;

        -- 4. Verify linked V7 journal entry is POSTED with source_type FIXED_ASSET_ACQUISITION
        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_entries
            WHERE id = NEW.journal_entry_id
              AND property_id = NEW.property_id
              AND source_type = 'FIXED_ASSET_ACQUISITION'
              AND source_id = NEW.id
              AND status = 'POSTED'
              AND total_amount = NEW.acquisition_cost
              AND currency = NEW.currency
              AND accounting_date = NEW.accounting_date
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must belong to property %, have source_type FIXED_ASSET_ACQUISITION, source_id %, status POSTED, total_amount %, currency %, and accounting_date %.',
                NEW.journal_entry_id, NEW.property_id, NEW.id, NEW.acquisition_cost, NEW.currency, NEW.accounting_date;
        END IF;

        -- 5. Verify exact two-line journal balance (Dr 15xx = acquisition_cost, Cr 1010/1020 = acquisition_cost)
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
              AND account_id = NEW.asset_account_id
              AND debit_amount = NEW.acquisition_cost
              AND credit_amount = 0.00
        ) OR NOT EXISTS (
            SELECT 1 FROM finance_journal_lines
            WHERE journal_entry_id = NEW.journal_entry_id
              AND account_id = NEW.payment_account_id
              AND credit_amount = NEW.acquisition_cost
              AND debit_amount = 0.00
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % lines do not match asset account % / payment account % for amount %.',
                NEW.journal_entry_id, NEW.asset_account_id, NEW.payment_account_id, NEW.acquisition_cost;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_fixed_asset_integrity ON fixed_assets;
CREATE TRIGGER trg_enforce_fixed_asset_integrity
BEFORE INSERT OR UPDATE OR DELETE ON fixed_assets
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_fixed_asset_integrity();

-- 9. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE fixed_asset_number_seq, finance_journal_entry_number_seq TO pms_app;
GRANT SELECT, INSERT ON property_asset_policies TO pms_app;
GRANT SELECT, INSERT, UPDATE (asset_name, description, room_id, location_label, operational_status) ON fixed_assets TO pms_app;
GRANT SELECT, INSERT ON finance_audit_events TO pms_app;
