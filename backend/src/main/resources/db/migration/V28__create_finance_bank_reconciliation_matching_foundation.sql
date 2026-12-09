-- Step 3.4.3.13B.22D.2: V28 Bank Reconciliation Draft Matching Foundation
-- Forward-only migration: adds composite uniqueness keys on V7 finance_journal_lines and V26 finance_bank_accounts,
-- and creates property/bank-account/GL-account-scoped finance_bank_reconciliation_matches with strict V28 lifecycle enforcement.

ALTER TABLE finance_journal_lines
    ADD CONSTRAINT uq_journal_lines_property_account_id
    UNIQUE (property_id, account_id, id);

ALTER TABLE finance_bank_accounts
    ADD CONSTRAINT uq_finance_bank_accounts_property_id_gl
    UNIQUE (property_id, id, gl_account_id);

CREATE TABLE finance_bank_reconciliation_matches (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    gl_account_id UUID NOT NULL,
    statement_line_id UUID NOT NULL,
    journal_line_id UUID NOT NULL,
    matched_amount NUMERIC(18, 2) NOT NULL,
    currency VARCHAR(3) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT_CONFIRMED',
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    match_notes VARCHAR(255),
    confirmed_by VARCHAR(100) NOT NULL,
    confirmed_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    unmatched_by VARCHAR(100),
    unmatched_at TIMESTAMPTZ,
    unmatch_reason VARCHAR(255),
    finalized_at TIMESTAMPTZ,

    CONSTRAINT fk_recon_matches_bank_account
        FOREIGN KEY (property_id, bank_account_id, gl_account_id)
        REFERENCES finance_bank_accounts(property_id, id, gl_account_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_matches_stmt_line
        FOREIGN KEY (property_id, bank_account_id, statement_line_id)
        REFERENCES finance_bank_statement_lines(property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_matches_journal_line
        FOREIGN KEY (property_id, gl_account_id, journal_line_id)
        REFERENCES finance_journal_lines(property_id, account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT uq_recon_match_idempotency
        UNIQUE (property_id, bank_account_id, idempotency_key),
    CONSTRAINT chk_recon_matches_amount_positive
        CHECK (matched_amount > 0.00),
    CONSTRAINT chk_recon_matches_currency
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_recon_matches_status
        CHECK (status IN ('DRAFT_CONFIRMED', 'FINALIZED', 'UNMATCHED')),
    CONSTRAINT chk_recon_matches_idempotency_not_blank
        CHECK (char_length(btrim(idempotency_key)) > 0),
    CONSTRAINT chk_recon_matches_fingerprint
        CHECK (request_fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_recon_matches_confirmed_by_not_blank
        CHECK (char_length(btrim(confirmed_by)) > 0),
    CONSTRAINT chk_recon_matches_lifecycle
        CHECK (
            (status = 'DRAFT_CONFIRMED' AND unmatched_at IS NULL AND unmatched_by IS NULL AND unmatch_reason IS NULL AND finalized_at IS NULL)
            OR (status = 'UNMATCHED' AND unmatched_at IS NOT NULL AND char_length(btrim(unmatched_by)) > 0 AND char_length(btrim(unmatch_reason)) > 0 AND finalized_at IS NULL)
            OR (status = 'FINALIZED' AND finalized_at IS NOT NULL AND unmatched_at IS NULL AND unmatched_by IS NULL AND unmatch_reason IS NULL)
        )
);

CREATE UNIQUE INDEX uq_recon_match_active_stmt_line
    ON finance_bank_reconciliation_matches (statement_line_id)
    WHERE status IN ('DRAFT_CONFIRMED', 'FINALIZED');

CREATE UNIQUE INDEX uq_recon_match_active_journal_line
    ON finance_bank_reconciliation_matches (journal_line_id)
    WHERE status IN ('DRAFT_CONFIRMED', 'FINALIZED');

CREATE INDEX idx_recon_matches_account_status
    ON finance_bank_reconciliation_matches (property_id, bank_account_id, status, confirmed_at DESC, id ASC);

CREATE OR REPLACE FUNCTION fn_validate_recon_match_lifecycle()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_bank_active BOOLEAN;
    v_bank_currency VARCHAR(3);
    v_stmt_direction VARCHAR(10);
    v_stmt_amount NUMERIC(18, 2);
    v_stmt_currency VARCHAR(3);
    v_stmt_status VARCHAR(20);
    v_gl_debit NUMERIC(18, 2);
    v_gl_credit NUMERIC(18, 2);
    v_gl_status VARCHAR(20);
    v_gl_currency VARCHAR(3);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Bank reconciliation match % cannot be deleted', OLD.id;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT_CONFIRMED' THEN
            RAISE EXCEPTION 'V28 reconciliation matches must be created in DRAFT_CONFIRMED status (attempted %)', NEW.status;
        END IF;

        SELECT ba.is_active, ba.currency
        INTO v_bank_active, v_bank_currency
        FROM finance_bank_accounts ba
        WHERE ba.id = NEW.bank_account_id
          AND ba.property_id = NEW.property_id
          AND ba.gl_account_id = NEW.gl_account_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Bank account % / GL account % mapping not found for property %', NEW.bank_account_id, NEW.gl_account_id, NEW.property_id;
        END IF;

        IF NOT v_bank_active THEN
            RAISE EXCEPTION 'Cannot confirm matches on inactive bank account %', NEW.bank_account_id;
        END IF;

        IF NEW.currency <> v_bank_currency THEN
            RAISE EXCEPTION 'Match currency % does not match bank account currency %', NEW.currency, v_bank_currency;
        END IF;

        SELECT sl.direction, sl.amount, si.currency, si.status
        INTO v_stmt_direction, v_stmt_amount, v_stmt_currency, v_stmt_status
        FROM finance_bank_statement_lines sl
        JOIN finance_bank_statement_imports si ON si.id = sl.import_batch_id
        WHERE sl.id = NEW.statement_line_id
          AND sl.property_id = NEW.property_id
          AND sl.bank_account_id = NEW.bank_account_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Statement line % not found for bank account %', NEW.statement_line_id, NEW.bank_account_id;
        END IF;

        IF v_stmt_status <> 'SEALED' THEN
            RAISE EXCEPTION 'Statement line % belongs to batch status %, expected SEALED', NEW.statement_line_id, v_stmt_status;
        END IF;

        IF v_stmt_currency <> NEW.currency THEN
            RAISE EXCEPTION 'Match currency % does not match statement currency %', NEW.currency, v_stmt_currency;
        END IF;

        IF v_stmt_amount <> NEW.matched_amount THEN
            RAISE EXCEPTION 'Matched amount % does not match statement line amount %', NEW.matched_amount, v_stmt_amount;
        END IF;

        SELECT jl.debit_amount, jl.credit_amount, je.status, je.currency
        INTO v_gl_debit, v_gl_credit, v_gl_status, v_gl_currency
        FROM finance_journal_lines jl
        JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
        WHERE jl.id = NEW.journal_line_id
          AND jl.property_id = NEW.property_id
          AND jl.account_id = NEW.gl_account_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Journal line % not found for GL account %', NEW.journal_line_id, NEW.gl_account_id;
        END IF;

        IF v_gl_status NOT IN ('POSTED', 'REVERSED') THEN
            RAISE EXCEPTION 'Journal line % belongs to journal status %, must be POSTED or REVERSED', NEW.journal_line_id, v_gl_status;
        END IF;

        IF v_gl_currency <> NEW.currency THEN
            RAISE EXCEPTION 'Match currency % does not match journal currency %', NEW.currency, v_gl_currency;
        END IF;

        IF v_stmt_direction = 'CREDIT' THEN
            IF v_gl_debit <> NEW.matched_amount OR v_gl_credit <> 0.00 THEN
                RAISE EXCEPTION 'Statement CREDIT (%) must match GL DEBIT of exact amount (%)', v_stmt_amount, NEW.matched_amount;
            END IF;
        ELSIF v_stmt_direction = 'DEBIT' THEN
            IF v_gl_credit <> NEW.matched_amount OR v_gl_debit <> 0.00 THEN
                RAISE EXCEPTION 'Statement DEBIT (%) must match GL CREDIT of exact amount (%)', v_stmt_amount, NEW.matched_amount;
            END IF;
        ELSE
            RAISE EXCEPTION 'Unsupported statement line direction %', v_stmt_direction;
        END IF;

        RETURN NEW;
    END IF;

    -- TG_OP = 'UPDATE'
    IF OLD.status <> 'DRAFT_CONFIRMED' THEN
        RAISE EXCEPTION 'Reconciliation match % in status % is immutable', OLD.id, OLD.status;
    END IF;

    IF NEW.status <> 'UNMATCHED' THEN
        RAISE EXCEPTION 'In V28, DRAFT_CONFIRMED match % can only transition to UNMATCHED (attempted %)', OLD.id, NEW.status;
    END IF;

    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.property_id IS DISTINCT FROM OLD.property_id
       OR NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id
       OR NEW.gl_account_id IS DISTINCT FROM OLD.gl_account_id
       OR NEW.statement_line_id IS DISTINCT FROM OLD.statement_line_id
       OR NEW.journal_line_id IS DISTINCT FROM OLD.journal_line_id
       OR NEW.matched_amount IS DISTINCT FROM OLD.matched_amount
       OR NEW.currency IS DISTINCT FROM OLD.currency
       OR NEW.idempotency_key IS DISTINCT FROM OLD.idempotency_key
       OR NEW.request_fingerprint IS DISTINCT FROM OLD.request_fingerprint
       OR NEW.match_notes IS DISTINCT FROM OLD.match_notes
       OR NEW.confirmed_by IS DISTINCT FROM OLD.confirmed_by
       OR NEW.confirmed_at IS DISTINCT FROM OLD.confirmed_at
       OR NEW.finalized_at IS DISTINCT FROM OLD.finalized_at THEN
        RAISE EXCEPTION 'Immutable match fields of % cannot be altered during unmatch', OLD.id;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_validate_recon_match_lifecycle
    BEFORE INSERT OR UPDATE OR DELETE ON finance_bank_reconciliation_matches
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_recon_match_lifecycle();

GRANT SELECT, INSERT, UPDATE ON finance_bank_reconciliation_matches TO pms_app;
