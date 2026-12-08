-- Step 3.4.3.13B.22C.2: V27 Bank Statement Import Foundation
-- Forward-only migration: defines property/bank-account-scoped statement import batches
-- and immutable statement transaction lines with DB-enforced arithmetic & sealing triggers.

CREATE TABLE finance_bank_statement_imports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    import_source VARCHAR(20) NOT NULL,
    statement_from DATE NOT NULL,
    statement_to DATE NOT NULL,
    currency VARCHAR(3) NOT NULL,
    opening_balance NUMERIC(18, 2) NOT NULL,
    closing_balance NUMERIC(18, 2) NOT NULL,
    source_file_name VARCHAR(255),
    source_file_sha256 CHAR(64),
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    line_count INTEGER NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    superseded_by_import_id UUID,
    imported_by VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    sealed_at TIMESTAMPTZ,
    voided_at TIMESTAMPTZ,
    voided_by VARCHAR(100),
    void_reason VARCHAR(255),

    CONSTRAINT fk_stmt_imports_bank_account
        FOREIGN KEY (property_id, bank_account_id)
        REFERENCES finance_bank_accounts(property_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT uq_stmt_imports_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_stmt_imports_property_account_id
        UNIQUE (property_id, bank_account_id, id),
    CONSTRAINT uq_stmt_imports_idempotency
        UNIQUE (property_id, bank_account_id, idempotency_key),
    CONSTRAINT fk_stmt_imports_superseded_by
        FOREIGN KEY (property_id, bank_account_id, superseded_by_import_id)
        REFERENCES finance_bank_statement_imports(property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_stmt_imports_source
        CHECK (import_source IN ('MANUAL_ENTRY', 'CSV_UPLOAD')),
    CONSTRAINT chk_stmt_imports_dates
        CHECK (statement_from <= statement_to),
    CONSTRAINT chk_stmt_imports_currency
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_stmt_imports_sha256
        CHECK (source_file_sha256 IS NULL OR source_file_sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_stmt_imports_idempotency_not_blank
        CHECK (char_length(btrim(idempotency_key)) > 0),
    CONSTRAINT chk_stmt_imports_fingerprint
        CHECK (request_fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_stmt_imports_line_count
        CHECK (line_count >= 1 AND line_count <= 1000),
    CONSTRAINT chk_stmt_imports_status
        CHECK (status IN ('DRAFT', 'SEALED', 'VOIDED')),
    CONSTRAINT chk_stmt_imports_lifecycle_timestamps
        CHECK (
            (status = 'DRAFT' AND sealed_at IS NULL AND voided_at IS NULL AND voided_by IS NULL)
            OR (status = 'SEALED' AND sealed_at IS NOT NULL AND voided_at IS NULL AND voided_by IS NULL)
            OR (status = 'VOIDED' AND sealed_at IS NOT NULL AND voided_at IS NOT NULL AND char_length(btrim(voided_by)) > 0)
        ),
    CONSTRAINT chk_stmt_imports_imported_by_not_blank
        CHECK (char_length(btrim(imported_by)) > 0)
);

CREATE UNIQUE INDEX uq_stmt_imports_file_sha256
    ON finance_bank_statement_imports (property_id, bank_account_id, source_file_sha256)
    WHERE source_file_sha256 IS NOT NULL AND status <> 'VOIDED';

CREATE INDEX idx_stmt_imports_account_period
    ON finance_bank_statement_imports (property_id, bank_account_id, statement_from DESC, created_at DESC);

CREATE TABLE finance_bank_statement_lines (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    import_batch_id UUID NOT NULL,
    line_sequence INTEGER NOT NULL,
    transaction_date DATE NOT NULL,
    value_date DATE NOT NULL,
    direction VARCHAR(10) NOT NULL,
    amount NUMERIC(18, 2) NOT NULL,
    bank_reference VARCHAR(120),
    narration VARCHAR(500) NOT NULL,
    running_statement_balance NUMERIC(18, 2),
    row_fingerprint CHAR(64) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_stmt_lines_import_batch
        FOREIGN KEY (property_id, bank_account_id, import_batch_id)
        REFERENCES finance_bank_statement_imports(property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT uq_stmt_lines_batch_sequence
        UNIQUE (import_batch_id, line_sequence),
    CONSTRAINT uq_stmt_lines_property_id
        UNIQUE (property_id, id),
    CONSTRAINT uq_stmt_lines_property_account_id
        UNIQUE (property_id, bank_account_id, id),
    CONSTRAINT chk_stmt_lines_sequence
        CHECK (line_sequence >= 1 AND line_sequence <= 1000),
    CONSTRAINT chk_stmt_lines_direction
        CHECK (direction IN ('CREDIT', 'DEBIT')),
    CONSTRAINT chk_stmt_lines_amount_positive
        CHECK (amount > 0.00),
    CONSTRAINT chk_stmt_lines_narration_not_blank
        CHECK (char_length(btrim(narration)) > 0),
    CONSTRAINT chk_stmt_lines_row_fingerprint
        CHECK (row_fingerprint ~ '^[0-9a-f]{64}$')
);

CREATE INDEX idx_stmt_lines_batch_seq
    ON finance_bank_statement_lines (import_batch_id, line_sequence);

CREATE INDEX idx_stmt_lines_account_date
    ON finance_bank_statement_lines (property_id, bank_account_id, transaction_date, id);

CREATE INDEX idx_stmt_lines_row_fingerprint
    ON finance_bank_statement_lines (property_id, bank_account_id, row_fingerprint);

CREATE OR REPLACE FUNCTION fn_enforce_stmt_import_immutability()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_bank_active BOOLEAN;
    v_bank_currency VARCHAR(3);
    v_actual_count INTEGER;
    v_credit_sum NUMERIC(18, 2);
    v_debit_sum NUMERIC(18, 2);
    v_out_of_range_count INTEGER;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Bank statement import batches cannot be deleted (status: %)', OLD.status;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' THEN
            RAISE EXCEPTION 'Bank statement import batches must be created in DRAFT status before sealing';
        END IF;

        SELECT ba.is_active, ba.currency
        INTO v_bank_active, v_bank_currency
        FROM finance_bank_accounts ba
        WHERE ba.id = NEW.bank_account_id
          AND ba.property_id = NEW.property_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Bank account % does not belong to property %', NEW.bank_account_id, NEW.property_id;
        END IF;

        IF NOT v_bank_active THEN
            RAISE EXCEPTION 'Cannot import statements into inactive bank account %', NEW.bank_account_id;
        END IF;

        IF NEW.currency <> v_bank_currency THEN
            RAISE EXCEPTION 'Statement currency % does not match bank account currency %', NEW.currency, v_bank_currency;
        END IF;

        RETURN NEW;
    END IF;

    -- TG_OP = 'UPDATE'
    -- In V27, SEALED and VOIDED batches are strictly immutable at the database level
    -- until a controlled, audited voiding/superseding workflow is added in a later migration.
    IF OLD.status IN ('SEALED', 'VOIDED') THEN
        RAISE EXCEPTION 'Bank statement import % in status % is immutable', OLD.id, OLD.status;
    END IF;

    -- OLD.status = 'DRAFT'
    IF NEW.status = 'VOIDED' THEN
        RAISE EXCEPTION 'DRAFT bank statement import % cannot transition directly to VOIDED', OLD.id;
    END IF;

    IF NEW.status = 'SEALED' THEN
        SELECT
            COUNT(*),
            COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE 0.00 END), 0.00),
            COALESCE(SUM(CASE WHEN direction = 'DEBIT' THEN amount ELSE 0.00 END), 0.00),
            COUNT(*) FILTER (WHERE transaction_date < NEW.statement_from OR transaction_date > NEW.statement_to)
        INTO
            v_actual_count,
            v_credit_sum,
            v_debit_sum,
            v_out_of_range_count
        FROM finance_bank_statement_lines
        WHERE import_batch_id = NEW.id;

        IF v_actual_count <> NEW.line_count THEN
            RAISE EXCEPTION 'Statement line_count % does not match persisted line count %', NEW.line_count, v_actual_count;
        END IF;

        IF v_out_of_range_count > 0 THEN
            RAISE EXCEPTION 'Statement import % contains % line(s) outside [%, %]', NEW.id, v_out_of_range_count, NEW.statement_from, NEW.statement_to;
        END IF;

        IF NEW.opening_balance + v_credit_sum - v_debit_sum <> NEW.closing_balance THEN
            RAISE EXCEPTION 'Statement arithmetic mismatch: opening (%) + credits (%) - debits (%) != closing (%)',
                NEW.opening_balance, v_credit_sum, v_debit_sum, NEW.closing_balance;
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_enforce_stmt_import_immutability
    BEFORE INSERT OR UPDATE OR DELETE ON finance_bank_statement_imports
    FOR EACH ROW
    EXECUTE FUNCTION fn_enforce_stmt_import_immutability();

CREATE OR REPLACE FUNCTION fn_enforce_stmt_line_immutability()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_batch_id UUID;
    v_status VARCHAR(20);
BEGIN
    v_batch_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.import_batch_id ELSE NEW.import_batch_id END;

    SELECT status INTO v_status
    FROM finance_bank_statement_imports
    WHERE id = v_batch_id;

    IF v_status IS NULL THEN
        RAISE EXCEPTION 'Parent bank statement import batch % not found', v_batch_id;
    END IF;

    IF v_status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Cannot % lines of % bank statement import batch %', TG_OP, v_status, v_batch_id;
    END IF;

    IF TG_OP = 'DELETE' THEN
        RETURN OLD;
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_enforce_stmt_line_immutability
    BEFORE INSERT OR UPDATE OR DELETE ON finance_bank_statement_lines
    FOR EACH ROW
    EXECUTE FUNCTION fn_enforce_stmt_line_immutability();

GRANT SELECT, INSERT, UPDATE ON finance_bank_statement_imports TO pms_app;
GRANT SELECT, INSERT ON finance_bank_statement_lines TO pms_app;
