-- ============================================================================
-- V23__create_fixed_asset_depreciation.sql
-- PMS Phase 2 - Step 3.4.3.13B.11B: Monthly Straight-Line Fixed Asset Depreciation
-- ============================================================================

-- 1. Expand API Idempotency Operation Constraint (preserving all V13-V22 values)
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
        'REGISTER_FIXED_ASSET',
        'APPROVE_DEPRECIATION_POLICY',
        'POST_FIXED_ASSET_DEPRECIATION'
    ));

-- 2. Append-Only, Versioned Property Depreciation Policies
CREATE TABLE property_depreciation_policies (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    policy_version INTEGER NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'UNVERIFIED',
    partial_month_convention VARCHAR(40) NOT NULL,
    idle_asset_treatment VARCHAR(40) NOT NULL DEFAULT 'CONTINUE_DEPRECIATION',
    effective_date DATE NOT NULL,
    supporting_policy_reference VARCHAR(255) NOT NULL,
    approval_rationale TEXT NOT NULL,
    approved_by VARCHAR(255) NOT NULL,
    approved_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_depr_policy_property
        FOREIGN KEY (property_id) REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT uq_depr_policy_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_depr_policy_property_version
        UNIQUE (property_id, policy_version),
    CONSTRAINT uq_depr_policy_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT chk_depr_policy_version
        CHECK (policy_version >= 1),
    CONSTRAINT chk_depr_policy_status
        CHECK (status IN ('UNVERIFIED', 'APPROVED')),
    CONSTRAINT chk_depr_policy_partial_month
        CHECK (partial_month_convention IN ('PRO_RATA_ACTUAL_DAYS', 'FULL_MONTH_IN_SERVICE', 'NEXT_FULL_MONTH')),
    CONSTRAINT chk_depr_policy_idle_treatment
        CHECK (idle_asset_treatment = 'CONTINUE_DEPRECIATION'),
    CONSTRAINT chk_depr_policy_non_blank
        CHECK (
            LENGTH(TRIM(supporting_policy_reference)) > 0
            AND LENGTH(TRIM(approval_rationale)) > 0
            AND LENGTH(TRIM(approved_by)) > 0
        )
);

CREATE INDEX idx_depr_policy_property_version
    ON property_depreciation_policies(property_id, policy_version DESC);

CREATE OR REPLACE FUNCTION fn_enforce_property_depreciation_policy_immutability()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_expected_version INTEGER;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Property depreciation policies are append-only and cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Property depreciation policies are strictly immutable. Publish a new policy version instead.';
    END IF;

    IF TG_OP = 'INSERT' THEN
        PERFORM 1 FROM properties WHERE id = NEW.property_id FOR UPDATE;
        SELECT COALESCE(MAX(policy_version), 0) + 1 INTO v_expected_version
        FROM property_depreciation_policies
        WHERE property_id = NEW.property_id;

        IF NEW.policy_version <> v_expected_version THEN
            RAISE EXCEPTION 'Financial integrity violation: Next depreciation policy_version for property % must be %, got %.',
                NEW.property_id, v_expected_version, NEW.policy_version;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_property_depreciation_policy_immutability ON property_depreciation_policies;
CREATE TRIGGER trg_enforce_property_depreciation_policy_immutability
BEFORE INSERT OR UPDATE OR DELETE ON property_depreciation_policies
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_property_depreciation_policy_immutability();

-- 3. Fixed Asset Depreciation Entries (Immutable Subledger)
CREATE TABLE fixed_asset_depreciation_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    fixed_asset_id UUID NOT NULL,
    depreciation_month DATE NOT NULL,
    accounting_date DATE NOT NULL,
    accounting_period_id UUID NOT NULL,
    depreciation_amount NUMERIC(19, 2) NOT NULL,
    cumulative_depreciation NUMERIC(19, 2) NOT NULL,
    remaining_net_book_value NUMERIC(19, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    depreciation_method VARCHAR(32) NOT NULL,
    depreciation_policy_id UUID NOT NULL,
    depreciation_policy_version INTEGER NOT NULL,
    asset_policy_id UUID NOT NULL,
    asset_policy_version INTEGER NOT NULL,
    expense_account_id UUID NOT NULL,
    accum_depr_account_id UUID NOT NULL,
    journal_entry_id UUID NOT NULL,
    status VARCHAR(32) NOT NULL DEFAULT 'POSTED',
    posted_at TIMESTAMPTZ NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    created_by VARCHAR(255) NOT NULL,
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint VARCHAR(64) NOT NULL,

    CONSTRAINT fk_depr_entry_property
        FOREIGN KEY (property_id) REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT fk_depr_entry_asset
        FOREIGN KEY (property_id, fixed_asset_id) REFERENCES fixed_assets(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_depr_entry_period
        FOREIGN KEY (property_id, accounting_period_id) REFERENCES finance_accounting_periods(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_depr_entry_policy
        FOREIGN KEY (property_id, depreciation_policy_id) REFERENCES property_depreciation_policies(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_depr_entry_asset_policy
        FOREIGN KEY (property_id, asset_policy_id) REFERENCES property_asset_policies(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_depr_entry_expense_account
        FOREIGN KEY (property_id, expense_account_id) REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_depr_entry_accum_account
        FOREIGN KEY (property_id, accum_depr_account_id) REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT fk_depr_entry_journal
        FOREIGN KEY (property_id, journal_entry_id) REFERENCES finance_journal_entries(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_depr_entry_asset_month
        UNIQUE (property_id, fixed_asset_id, depreciation_month),
    CONSTRAINT uq_depr_entry_idempotency
        UNIQUE (property_id, idempotency_key),
    CONSTRAINT chk_depr_entry_month_first_day
        CHECK (EXTRACT(DAY FROM depreciation_month) = 1),
    CONSTRAINT chk_depr_entry_amount
        CHECK (depreciation_amount > 0),
    CONSTRAINT chk_depr_entry_cumulative
        CHECK (cumulative_depreciation > 0),
    CONSTRAINT chk_depr_entry_nbv
        CHECK (remaining_net_book_value >= 0),
    CONSTRAINT chk_depr_entry_currency
        CHECK (currency = 'INR'),
    CONSTRAINT chk_depr_entry_method
        CHECK (depreciation_method = 'STRAIGHT_LINE'),
    CONSTRAINT chk_depr_entry_status
        CHECK (status = 'POSTED'),
    CONSTRAINT chk_depr_entry_created_by
        CHECK (LENGTH(TRIM(created_by)) > 0)
);

CREATE INDEX idx_depr_entry_asset_month
    ON fixed_asset_depreciation_entries(property_id, fixed_asset_id, depreciation_month ASC);

-- 4. Least-Privilege Row-Lock Helper for Fixed Assets
CREATE OR REPLACE FUNCTION fn_lock_fixed_asset_for_depreciation(
    p_property_id UUID,
    p_asset_id UUID
)
RETURNS UUID
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_id UUID;
BEGIN
    SELECT id INTO v_id
    FROM fixed_assets
    WHERE id = p_asset_id
      AND property_id = p_property_id
    FOR UPDATE;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Fixed asset % not found for property %.', p_asset_id, p_property_id;
    END IF;

    RETURN v_id;
END;
$$ LANGUAGE plpgsql;

REVOKE ALL ON FUNCTION fn_lock_fixed_asset_for_depreciation(UUID, UUID) FROM PUBLIC;

-- 5. Depreciation Immutability, Schedule & V7 Journal Integrity Trigger
CREATE OR REPLACE FUNCTION fn_enforce_fixed_asset_depreciation_integrity()
RETURNS TRIGGER
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_asset RECORD;
    v_policy RECORD;
    v_expected_policy_id UUID;
    v_first_policy_convention VARCHAR(40);
    v_period RECORD;
    v_property_timezone VARCHAR(64);
    v_property_today DATE;
    v_locked_until DATE;
    v_month_end DATE;
    v_in_service_month DATE;
    v_first_eligible_month DATE;
    v_last_eligible_month DATE;
    v_prior_count INTEGER;
    v_prior_cumulative NUMERIC(19, 2);
    v_depreciable_amount NUMERIC(19, 2);
    v_base_monthly NUMERIC(19, 2);
    v_remaining_depreciable NUMERIC(19, 2);
    v_days_in_month INTEGER;
    v_days_in_service INTEGER;
    v_expected_amount NUMERIC(19, 2);
    v_expense_code VARCHAR(50);
    v_accum_code VARCHAR(50);
    v_journal_line_count INTEGER;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Posted depreciation entries cannot be deleted.';
    END IF;

    IF TG_OP = 'UPDATE' THEN
        RAISE EXCEPTION 'Financial integrity violation: Posted depreciation entries are strictly immutable.';
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'POSTED' THEN
            RAISE EXCEPTION 'Financial integrity violation: New depreciation entries must be created in POSTED status.';
        END IF;

        -- 1. Lock parent fixed_assets row FOR UPDATE before reading cumulative depreciation
        SELECT * INTO v_asset
        FROM fixed_assets
        WHERE id = NEW.fixed_asset_id
          AND property_id = NEW.property_id
        FOR UPDATE;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Financial integrity violation: Fixed asset % not found for property %.',
                NEW.fixed_asset_id, NEW.property_id;
        END IF;

        IF v_asset.status <> 'POSTED' THEN
            RAISE EXCEPTION 'Financial integrity violation: Fixed asset % is not POSTED.', NEW.fixed_asset_id;
        END IF;

        IF v_asset.depreciation_method <> 'STRAIGHT_LINE' THEN
            RAISE EXCEPTION 'Financial integrity violation: Only STRAIGHT_LINE depreciation is supported (asset method: %).',
                v_asset.depreciation_method;
        END IF;

        IF NEW.asset_policy_id IS DISTINCT FROM v_asset.policy_id
           OR NEW.asset_policy_version IS DISTINCT FROM v_asset.policy_version THEN
            RAISE EXCEPTION 'Financial integrity violation: Asset policy reference does not match original V22 asset policy.';
        END IF;

        IF NEW.currency IS DISTINCT FROM v_asset.currency THEN
            RAISE EXCEPTION 'Financial integrity violation: Currency mismatch between asset (%) and depreciation (%).',
                v_asset.currency, NEW.currency;
        END IF;

        -- 2. Verify latest applicable approved depreciation policy
        SELECT * INTO v_policy
        FROM property_depreciation_policies
        WHERE id = NEW.depreciation_policy_id
          AND property_id = NEW.property_id;

        IF NOT FOUND OR v_policy.status <> 'APPROVED' OR v_policy.policy_version <> NEW.depreciation_policy_version THEN
            RAISE EXCEPTION 'Financial integrity violation: Depreciation policy % is missing or not APPROVED.',
                NEW.depreciation_policy_id;
        END IF;

        IF v_policy.effective_date > NEW.accounting_date THEN
            RAISE EXCEPTION 'Financial integrity violation: Depreciation policy effective_date (%) is after accounting_date (%).',
                v_policy.effective_date, NEW.accounting_date;
        END IF;

        SELECT id INTO v_expected_policy_id
        FROM property_depreciation_policies
        WHERE property_id = NEW.property_id
          AND effective_date <= NEW.accounting_date
        ORDER BY policy_version DESC
        LIMIT 1;

        IF v_expected_policy_id IS NULL OR NEW.depreciation_policy_id IS DISTINCT FROM v_expected_policy_id THEN
            RAISE EXCEPTION 'Financial integrity violation: Depreciation policy % is not the latest applicable policy (%) for accounting_date %.',
                NEW.depreciation_policy_id, v_expected_policy_id, NEW.accounting_date;
        END IF;

        -- 3. Verify OPEN accounting period and books_locked_until_date
        SELECT books_locked_until_date INTO v_locked_until
        FROM property_financial_settings
        WHERE property_id = NEW.property_id;

        IF v_locked_until IS NOT NULL AND NEW.accounting_date <= v_locked_until THEN
            RAISE EXCEPTION 'Financial integrity violation: Accounting date % is on or before books_locked_until_date %.',
                NEW.accounting_date, v_locked_until;
        END IF;

        SELECT * INTO v_period
        FROM finance_accounting_periods
        WHERE id = NEW.accounting_period_id
          AND property_id = NEW.property_id;

        IF NOT FOUND OR v_period.status <> 'OPEN'
           OR NEW.accounting_date < v_period.start_date
           OR NEW.accounting_date > v_period.end_date THEN
            RAISE EXCEPTION 'Financial integrity violation: Accounting date % is not within OPEN accounting period %.',
                NEW.accounting_date, NEW.accounting_period_id;
        END IF;

        -- 4. Verify completed month relative to property timezone and accounting_date
        SELECT COALESCE(NULLIF(TRIM(timezone), ''), 'Asia/Kolkata')
        INTO v_property_timezone
        FROM properties
        WHERE id = NEW.property_id;

        v_property_today := (CURRENT_TIMESTAMP AT TIME ZONE v_property_timezone)::DATE;

        IF NEW.accounting_date > v_property_today THEN
            RAISE EXCEPTION 'Financial integrity violation: Accounting date % cannot be in the future (property current date: %).',
                NEW.accounting_date, v_property_today;
        END IF;

        v_month_end := (NEW.depreciation_month + INTERVAL '1 month - 1 day')::DATE;
        IF v_month_end >= v_property_today THEN
            RAISE EXCEPTION 'Financial integrity violation: Depreciation month % (end %) has not completed as of property current date %.',
                NEW.depreciation_month, v_month_end, v_property_today;
        END IF;

        IF v_month_end > NEW.accounting_date THEN
            RAISE EXCEPTION 'Financial integrity violation: Depreciation month % (end %) has not completed on accounting_date %.',
                NEW.depreciation_month, v_month_end, NEW.accounting_date;
        END IF;

        SELECT COUNT(*), COALESCE(SUM(depreciation_amount), 0.00)
        INTO v_prior_count, v_prior_cumulative
        FROM fixed_asset_depreciation_entries
        WHERE fixed_asset_id = NEW.fixed_asset_id
          AND property_id = NEW.property_id
          AND status = 'POSTED';

        IF v_prior_count > 0 THEN
            SELECT p.partial_month_convention INTO v_first_policy_convention
            FROM fixed_asset_depreciation_entries e
            JOIN property_depreciation_policies p ON e.depreciation_policy_id = p.id
            WHERE e.fixed_asset_id = NEW.fixed_asset_id
              AND e.property_id = NEW.property_id
            ORDER BY e.depreciation_month ASC
            LIMIT 1;

            IF v_first_policy_convention IS DISTINCT FROM v_policy.partial_month_convention THEN
                RAISE EXCEPTION 'Financial integrity violation: Cannot change partial_month_convention from % to % on an already-started schedule.',
                    v_first_policy_convention, v_policy.partial_month_convention;
            END IF;
        END IF;

        v_in_service_month := DATE_TRUNC('month', v_asset.in_service_date)::DATE;
        IF v_policy.partial_month_convention = 'NEXT_FULL_MONTH' THEN
            v_first_eligible_month := (v_in_service_month + INTERVAL '1 month')::DATE;
            v_last_eligible_month := (v_first_eligible_month + ((v_asset.useful_life_months - 1) * INTERVAL '1 month'))::DATE;
        ELSIF v_policy.partial_month_convention = 'FULL_MONTH_IN_SERVICE' THEN
            v_first_eligible_month := v_in_service_month;
            v_last_eligible_month := (v_first_eligible_month + ((v_asset.useful_life_months - 1) * INTERVAL '1 month'))::DATE;
        ELSE
            -- PRO_RATA_ACTUAL_DAYS
            v_first_eligible_month := v_in_service_month;
            IF EXTRACT(DAY FROM v_asset.in_service_date) = 1 THEN
                v_last_eligible_month := (v_first_eligible_month + ((v_asset.useful_life_months - 1) * INTERVAL '1 month'))::DATE;
            ELSE
                v_last_eligible_month := (v_first_eligible_month + (v_asset.useful_life_months * INTERVAL '1 month'))::DATE;
            END IF;
        END IF;

        IF NEW.depreciation_month < v_first_eligible_month OR NEW.depreciation_month > v_last_eligible_month THEN
            RAISE EXCEPTION 'Financial integrity violation: Depreciation month % is outside eligible schedule [% .. %].',
                NEW.depreciation_month, v_first_eligible_month, v_last_eligible_month;
        END IF;

        IF NEW.depreciation_month > v_first_eligible_month THEN
            IF NOT EXISTS (
                SELECT 1 FROM fixed_asset_depreciation_entries
                WHERE property_id = NEW.property_id
                  AND fixed_asset_id = NEW.fixed_asset_id
                  AND depreciation_month = (NEW.depreciation_month - INTERVAL '1 month')::DATE
                  AND status = 'POSTED'
            ) THEN
                RAISE EXCEPTION 'Financial integrity violation: Prior depreciation month % must be posted before %.',
                    (NEW.depreciation_month - INTERVAL '1 month')::DATE, NEW.depreciation_month;
            END IF;
        END IF;

        -- 5. Compute & verify exact straight-line depreciation, cumulative total, and salvage floor
        v_depreciable_amount := v_asset.acquisition_cost - v_asset.salvage_value;
        v_remaining_depreciable := v_depreciable_amount - v_prior_cumulative;

        IF v_remaining_depreciable <= 0.00 THEN
            RAISE EXCEPTION 'Financial integrity violation: Fixed asset % is already fully depreciated.', NEW.fixed_asset_id;
        END IF;

        v_base_monthly := ROUND(v_depreciable_amount / v_asset.useful_life_months, 2);

        IF NEW.depreciation_month = v_last_eligible_month THEN
            v_expected_amount := v_remaining_depreciable;
        ELSIF v_policy.partial_month_convention = 'PRO_RATA_ACTUAL_DAYS'
              AND NEW.depreciation_month = v_first_eligible_month
              AND EXTRACT(DAY FROM v_asset.in_service_date) > 1 THEN
            v_days_in_month := EXTRACT(DAY FROM v_month_end)::INTEGER;
            v_days_in_service := v_days_in_month - EXTRACT(DAY FROM v_asset.in_service_date)::INTEGER + 1;
            v_expected_amount := ROUND((v_base_monthly * v_days_in_service) / v_days_in_month, 2);
        ELSE
            v_expected_amount := v_base_monthly;
        END IF;

        IF v_expected_amount > v_remaining_depreciable THEN
            v_expected_amount := v_remaining_depreciable;
        END IF;

        IF NEW.depreciation_amount IS DISTINCT FROM v_expected_amount THEN
            RAISE EXCEPTION 'Financial integrity violation: Expected depreciation_amount % for month %, got %.',
                v_expected_amount, NEW.depreciation_month, NEW.depreciation_amount;
        END IF;

        IF NEW.cumulative_depreciation IS DISTINCT FROM (v_prior_cumulative + NEW.depreciation_amount) THEN
            RAISE EXCEPTION 'Financial integrity violation: Expected cumulative_depreciation %, got %.',
                (v_prior_cumulative + NEW.depreciation_amount), NEW.cumulative_depreciation;
        END IF;

        IF NEW.cumulative_depreciation > v_depreciable_amount THEN
            RAISE EXCEPTION 'Financial integrity violation: Cumulative depreciation % would exceed depreciable amount %.',
                NEW.cumulative_depreciation, v_depreciable_amount;
        END IF;

        IF NEW.remaining_net_book_value IS DISTINCT FROM (v_asset.acquisition_cost - NEW.cumulative_depreciation)
           OR NEW.remaining_net_book_value < v_asset.salvage_value THEN
            RAISE EXCEPTION 'Financial integrity violation: Net book value % violates salvage floor %.',
                NEW.remaining_net_book_value, v_asset.salvage_value;
        END IF;

        -- 6. Verify 5400 and 1590 active posting accounts and exact 2-line POSTED V7 journal
        SELECT account_code INTO v_expense_code
        FROM finance_accounts
        WHERE id = NEW.expense_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_expense_code IS DISTINCT FROM '5400' THEN
            RAISE EXCEPTION 'Financial integrity violation: Depreciation must debit account 5400, got %.', v_expense_code;
        END IF;

        SELECT account_code INTO v_accum_code
        FROM finance_accounts
        WHERE id = NEW.accum_depr_account_id
          AND property_id = NEW.property_id
          AND is_active = TRUE
          AND is_allow_posting = TRUE;

        IF v_accum_code IS DISTINCT FROM '1590' THEN
            RAISE EXCEPTION 'Financial integrity violation: Depreciation must credit account 1590, got %.', v_accum_code;
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_entries
            WHERE id = NEW.journal_entry_id
              AND property_id = NEW.property_id
              AND source_type = 'FIXED_ASSET_DEPRECIATION'
              AND source_id = NEW.id
              AND status = 'POSTED'
              AND total_amount = NEW.depreciation_amount
              AND currency = NEW.currency
              AND accounting_date = NEW.accounting_date
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked journal entry % must be POSTED with source_type FIXED_ASSET_DEPRECIATION and matching amount/date.',
                NEW.journal_entry_id;
        END IF;

        SELECT COUNT(*) INTO v_journal_line_count
        FROM finance_journal_lines
        WHERE journal_entry_id = NEW.journal_entry_id;

        IF v_journal_line_count <> 2 THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked depreciation journal % must have exactly 2 lines, got %.',
                NEW.journal_entry_id, v_journal_line_count;
        END IF;

        IF NOT EXISTS (
            SELECT 1 FROM finance_journal_lines
            WHERE journal_entry_id = NEW.journal_entry_id
              AND account_id = NEW.expense_account_id
              AND debit_amount = NEW.depreciation_amount
              AND credit_amount = 0.00
        ) OR NOT EXISTS (
            SELECT 1 FROM finance_journal_lines
            WHERE journal_entry_id = NEW.journal_entry_id
              AND account_id = NEW.accum_depr_account_id
              AND credit_amount = NEW.depreciation_amount
              AND debit_amount = 0.00
        ) THEN
            RAISE EXCEPTION 'Financial integrity violation: Linked depreciation journal % lines do not match 5400/1590 for amount %.',
                NEW.journal_entry_id, NEW.depreciation_amount;
        END IF;
    END IF;

    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

DROP TRIGGER IF EXISTS trg_enforce_fixed_asset_depreciation_integrity ON fixed_asset_depreciation_entries;
CREATE TRIGGER trg_enforce_fixed_asset_depreciation_integrity
BEFORE INSERT OR UPDATE OR DELETE ON fixed_asset_depreciation_entries
FOR EACH ROW
EXECUTE FUNCTION fn_enforce_fixed_asset_depreciation_integrity();

-- 6. Runtime Permissions for Application Principal
GRANT USAGE, SELECT ON SEQUENCE finance_journal_entry_number_seq TO pms_app;
GRANT SELECT, INSERT ON property_depreciation_policies TO pms_app;
GRANT SELECT, INSERT ON fixed_asset_depreciation_entries TO pms_app;
GRANT SELECT, INSERT ON finance_audit_events TO pms_app;
GRANT EXECUTE ON FUNCTION fn_lock_fixed_asset_for_depreciation(UUID, UUID) TO pms_app;
