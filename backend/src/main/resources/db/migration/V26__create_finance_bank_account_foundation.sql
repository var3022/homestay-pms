-- Step 3.4.3.13B.22B: Property Bank Account Foundation V1
-- Forward-only migration: defines property-scoped physical bank account metadata
-- mapped 1:1 to eligible ASSET / BANK general ledger accounts in finance_accounts.

CREATE TABLE finance_bank_accounts (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    gl_account_id UUID NOT NULL,
    account_label VARCHAR(120) NOT NULL,
    bank_name VARCHAR(120) NOT NULL,
    account_holder_name VARCHAR(150),
    masked_account_number VARCHAR(32),
    ifsc_or_branch_code VARCHAR(32),
    account_type VARCHAR(20) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    opening_reconciliation_balance NUMERIC(18, 2),
    opening_reconciliation_date DATE,
    is_active BOOLEAN NOT NULL DEFAULT TRUE,
    deactivated_at TIMESTAMPTZ,
    created_by VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_finance_bank_accounts_property
        FOREIGN KEY (property_id) REFERENCES properties(id) ON DELETE RESTRICT,
    CONSTRAINT uq_finance_bank_accounts_property_id
        UNIQUE (property_id, id),
    CONSTRAINT fk_finance_bank_accounts_gl_account
        FOREIGN KEY (property_id, gl_account_id) REFERENCES finance_accounts(property_id, id) ON DELETE RESTRICT,
    CONSTRAINT uq_finance_bank_accounts_property_gl_account
        UNIQUE (property_id, gl_account_id),
    CONSTRAINT chk_finance_bank_accounts_label_not_blank
        CHECK (char_length(btrim(account_label)) > 0),
    CONSTRAINT chk_finance_bank_accounts_bank_name_not_blank
        CHECK (char_length(btrim(bank_name)) > 0),
    CONSTRAINT chk_finance_bank_accounts_masked_number
        CHECK (
            masked_account_number IS NULL
            OR (
                char_length(btrim(masked_account_number)) BETWEEN 4 AND 32
                AND masked_account_number !~ '[0-9]{7,}'
                AND char_length(regexp_replace(masked_account_number, '[^0-9]', '', 'g')) <= 6
            )
        ),
    CONSTRAINT chk_finance_bank_accounts_type
        CHECK (account_type IN ('CURRENT', 'SAVINGS', 'OD_CC')),
    CONSTRAINT chk_finance_bank_accounts_currency
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_finance_bank_accounts_opening_pair
        CHECK (
            (opening_reconciliation_balance IS NULL AND opening_reconciliation_date IS NULL)
            OR (opening_reconciliation_balance IS NOT NULL AND opening_reconciliation_date IS NOT NULL)
        ),
    CONSTRAINT chk_finance_bank_accounts_active_deactivated
        CHECK (
            (is_active = TRUE AND deactivated_at IS NULL)
            OR (is_active = FALSE AND deactivated_at IS NOT NULL)
        ),
    CONSTRAINT chk_finance_bank_accounts_created_by_not_blank
        CHECK (char_length(btrim(created_by)) > 0)
);

CREATE UNIQUE INDEX uq_finance_bank_accounts_property_label
    ON finance_bank_accounts (property_id, LOWER(BTRIM(account_label)));

CREATE INDEX idx_finance_bank_accounts_property_active
    ON finance_bank_accounts (property_id, is_active);

CREATE OR REPLACE FUNCTION fn_validate_finance_bank_account_integrity()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_account_code VARCHAR(50);
    v_account_type VARCHAR(20);
    v_account_category VARCHAR(50);
    v_mapping_code VARCHAR(50);
    v_allow_posting BOOLEAN;
    v_account_active BOOLEAN;
    v_base_currency VARCHAR(3);
BEGIN
    IF TG_OP = 'UPDATE' THEN
        IF NEW.property_id IS DISTINCT FROM OLD.property_id THEN
            RAISE EXCEPTION 'property_id of a registered bank account cannot be changed';
        END IF;
        IF NEW.gl_account_id IS DISTINCT FROM OLD.gl_account_id THEN
            RAISE EXCEPTION 'Mapped gl_account_id of a registered bank account cannot be changed';
        END IF;
        IF NEW.currency IS DISTINCT FROM OLD.currency THEN
            RAISE EXCEPTION 'Currency of a registered bank account cannot be changed';
        END IF;
    END IF;

    SELECT
        fa.account_code,
        fa.account_type,
        fa.account_category,
        fa.standard_mapping_code,
        fa.is_allow_posting,
        fa.is_active
    INTO
        v_account_code,
        v_account_type,
        v_account_category,
        v_mapping_code,
        v_allow_posting,
        v_account_active
    FROM finance_accounts fa
    WHERE fa.id = NEW.gl_account_id
      AND fa.property_id = NEW.property_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'GL account % does not belong to property %', NEW.gl_account_id, NEW.property_id;
    END IF;

    IF v_account_type <> 'ASSET' THEN
        RAISE EXCEPTION 'Mapped GL account % must have account_type ASSET (found %)', v_account_code, v_account_type;
    END IF;

    IF v_account_category IN ('CASH_AND_EQUIVALENTS', 'CLEARING')
       OR v_mapping_code IN ('USALI_CASH', 'USALI_CLEARING')
       OR v_account_code IN ('1010', '1030') THEN
        RAISE EXCEPTION 'Cash and clearing GL accounts (% / %) cannot be mapped as physical bank accounts', v_account_code, v_account_category;
    END IF;

    IF v_account_category <> 'BANK' THEN
        RAISE EXCEPTION 'Mapped GL account % must have account_category BANK (found %)', v_account_code, v_account_category;
    END IF;

    IF NOT v_allow_posting THEN
        RAISE EXCEPTION 'Mapped GL account % must allow direct posting', v_account_code;
    END IF;

    IF (TG_OP = 'INSERT' OR (TG_OP = 'UPDATE' AND NOT OLD.is_active AND NEW.is_active))
       AND NOT v_account_active THEN
        RAISE EXCEPTION 'Mapped GL account % must be active for bank registration or reactivation', v_account_code;
    END IF;

    SELECT pfs.base_currency
    INTO v_base_currency
    FROM property_financial_settings pfs
    WHERE pfs.property_id = NEW.property_id;

    IF FOUND AND NEW.currency <> v_base_currency THEN
        RAISE EXCEPTION 'Bank account currency % must match property base currency %', NEW.currency, v_base_currency;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_validate_finance_bank_account_integrity
    BEFORE INSERT OR UPDATE ON finance_bank_accounts
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_finance_bank_account_integrity();

GRANT SELECT, INSERT, UPDATE ON finance_bank_accounts TO pms_app;
