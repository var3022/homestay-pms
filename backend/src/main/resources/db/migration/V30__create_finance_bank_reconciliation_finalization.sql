-- Step 3.4.3.13B.22F.2: V30 Authorized Bank Reconciliation Finalization, Historical Cutoff & Lineage
-- Forward-only migration implementing Plan A:
-- 1. Mandatory historical Bank GL cutoff triggers on finance_journal_entries / finance_journal_lines
-- 2. Immutable finalized session snapshots and V28 match finalization linkage
-- 3. Immutable outstanding-item evidence and carry-forward / clearing lineage
-- 4. Reversal-pair integrity on draft classifications and outstanding items
-- 5. Least-privilege grants + SECURITY DEFINER fn_finalize_bank_reconciliation_session(...)

ALTER TABLE finance_bank_reconciliation_sessions
    ADD COLUMN finalized_by VARCHAR(100),
    ADD COLUMN finalized_at TIMESTAMPTZ,
    ADD COLUMN finalization_idempotency_key VARCHAR(128),
    ADD COLUMN actual_gl_book_balance NUMERIC(18, 2),
    ADD COLUMN verified_deposits_in_transit_total NUMERIC(18, 2),
    ADD COLUMN verified_unpresented_payments_total NUMERIC(18, 2),
    ADD COLUMN adjusted_bank_balance NUMERIC(18, 2),
    ADD COLUMN reconciled_difference NUMERIC(18, 2);

ALTER TABLE finance_bank_reconciliation_sessions
    DROP CONSTRAINT chk_recon_sessions_status,
    DROP CONSTRAINT chk_recon_sessions_lifecycle;

ALTER TABLE finance_bank_reconciliation_sessions
    ADD CONSTRAINT chk_recon_sessions_status
        CHECK (status IN ('DRAFT', 'CANCELLED', 'FINALIZED')),
    ADD CONSTRAINT chk_recon_sessions_lifecycle
        CHECK (
            (status = 'DRAFT'
                AND cancelled_at IS NULL AND cancelled_by IS NULL AND cancel_reason IS NULL
                AND finalized_at IS NULL AND finalized_by IS NULL AND finalization_idempotency_key IS NULL
                AND actual_gl_book_balance IS NULL AND verified_deposits_in_transit_total IS NULL
                AND verified_unpresented_payments_total IS NULL AND adjusted_bank_balance IS NULL
                AND reconciled_difference IS NULL)
            OR (status = 'CANCELLED'
                AND cancelled_at IS NOT NULL AND char_length(btrim(cancelled_by)) > 0 AND char_length(btrim(cancel_reason)) > 0
                AND finalized_at IS NULL AND finalized_by IS NULL AND finalization_idempotency_key IS NULL
                AND actual_gl_book_balance IS NULL AND verified_deposits_in_transit_total IS NULL
                AND verified_unpresented_payments_total IS NULL AND adjusted_bank_balance IS NULL
                AND reconciled_difference IS NULL)
            OR (status = 'FINALIZED'
                AND cancelled_at IS NULL AND cancelled_by IS NULL AND cancel_reason IS NULL
                AND finalized_at IS NOT NULL AND char_length(btrim(finalized_by)) > 0
                AND finalization_idempotency_key IS NOT NULL AND char_length(btrim(finalization_idempotency_key)) > 0
                AND actual_gl_book_balance IS NOT NULL AND verified_deposits_in_transit_total IS NOT NULL
                AND verified_unpresented_payments_total IS NOT NULL AND adjusted_bank_balance IS NOT NULL
                AND reconciled_difference = 0.00)
        );

CREATE UNIQUE INDEX uq_recon_sessions_finalization_idem
    ON finance_bank_reconciliation_sessions (property_id, bank_account_id, finalization_idempotency_key)
    WHERE finalization_idempotency_key IS NOT NULL;

REVOKE UPDATE (
    finalized_by,
    finalized_at,
    finalization_idempotency_key,
    actual_gl_book_balance,
    verified_deposits_in_transit_total,
    verified_unpresented_payments_total,
    adjusted_bank_balance,
    reconciled_difference
) ON finance_bank_reconciliation_sessions FROM pms_app;

ALTER TABLE finance_bank_reconciliation_matches
    ADD COLUMN finalized_session_id UUID;

ALTER TABLE finance_bank_reconciliation_matches
    DROP CONSTRAINT chk_recon_matches_lifecycle;

ALTER TABLE finance_bank_reconciliation_matches
    ADD CONSTRAINT fk_recon_matches_finalized_session
        FOREIGN KEY (property_id, bank_account_id, finalized_session_id)
        REFERENCES finance_bank_reconciliation_sessions (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT uq_recon_matches_fin_lineage
        UNIQUE (property_id, bank_account_id, finalized_session_id, journal_line_id, matched_amount, id),
    ADD CONSTRAINT chk_recon_matches_lifecycle
        CHECK (
            (status = 'DRAFT_CONFIRMED' AND unmatched_at IS NULL AND unmatched_by IS NULL AND unmatch_reason IS NULL
                AND finalized_at IS NULL AND finalized_session_id IS NULL)
            OR (status = 'UNMATCHED' AND unmatched_at IS NOT NULL AND char_length(btrim(unmatched_by)) > 0
                AND char_length(btrim(unmatch_reason)) > 0 AND finalized_at IS NULL AND finalized_session_id IS NULL)
            OR (status = 'FINALIZED' AND finalized_at IS NOT NULL AND finalized_session_id IS NOT NULL
                AND unmatched_at IS NULL AND unmatched_by IS NULL AND unmatch_reason IS NULL)
        );

REVOKE UPDATE (finalized_at, finalized_session_id) ON finance_bank_reconciliation_matches FROM pms_app;

ALTER TABLE finance_bank_reconciliation_draft_classifications
    ADD COLUMN paired_journal_line_id UUID;

ALTER TABLE finance_bank_reconciliation_draft_classifications
    ADD CONSTRAINT fk_recon_draft_class_paired_gl_line
        FOREIGN KEY (property_id, gl_account_id, paired_journal_line_id)
        REFERENCES finance_journal_lines (property_id, account_id, id)
        ON DELETE RESTRICT,
    ADD CONSTRAINT chk_recon_draft_class_reversal_pair
        CHECK (
            (classification = 'REVERSAL_UNMATCHED_GL' AND source_domain = 'GL_LINE'
                AND paired_journal_line_id IS NOT NULL AND paired_journal_line_id <> journal_line_id)
            OR (classification <> 'REVERSAL_UNMATCHED_GL' AND paired_journal_line_id IS NULL)
        );

CREATE TABLE finance_bank_reconciliation_outstanding_items (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    gl_account_id UUID NOT NULL,
    origin_session_id UUID NOT NULL,
    root_outstanding_item_id UUID NOT NULL,
    carried_from_outstanding_item_id UUID,
    journal_line_id UUID NOT NULL,
    paired_journal_line_id UUID,
    classification VARCHAR(40) NOT NULL,
    item_amount NUMERIC(18, 2) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT uq_recon_oi_prop_bank_id
        UNIQUE (property_id, bank_account_id, id),
    CONSTRAINT uq_recon_oi_session_gl_line
        UNIQUE (property_id, bank_account_id, gl_account_id, origin_session_id, journal_line_id),
    CONSTRAINT uq_recon_oi_root_session
        UNIQUE (root_outstanding_item_id, origin_session_id),
    CONSTRAINT uq_recon_oi_carry_lineage
        UNIQUE (property_id, bank_account_id, gl_account_id, journal_line_id, classification, item_amount, root_outstanding_item_id, id),
    CONSTRAINT uq_recon_oi_res_lineage
        UNIQUE (property_id, bank_account_id, journal_line_id, item_amount, id),
    CONSTRAINT fk_recon_oi_session
        FOREIGN KEY (property_id, bank_account_id, origin_session_id)
        REFERENCES finance_bank_reconciliation_sessions (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_oi_gl_line
        FOREIGN KEY (property_id, gl_account_id, journal_line_id)
        REFERENCES finance_journal_lines (property_id, account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_oi_paired_gl_line
        FOREIGN KEY (property_id, gl_account_id, paired_journal_line_id)
        REFERENCES finance_journal_lines (property_id, account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_oi_parent_carry
        FOREIGN KEY (property_id, bank_account_id, gl_account_id, journal_line_id, classification, item_amount, root_outstanding_item_id, carried_from_outstanding_item_id)
        REFERENCES finance_bank_reconciliation_outstanding_items (property_id, bank_account_id, gl_account_id, journal_line_id, classification, item_amount, root_outstanding_item_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_recon_oi_classification
        CHECK (classification IN ('DEPOSIT_IN_TRANSIT', 'UNPRESENTED_PAYMENT', 'REVERSAL_UNMATCHED_GL')),
    CONSTRAINT chk_recon_oi_amount_positive
        CHECK (item_amount > 0.00),
    CONSTRAINT chk_recon_oi_root_self
        CHECK (
            (carried_from_outstanding_item_id IS NULL AND root_outstanding_item_id = id)
            OR (carried_from_outstanding_item_id IS NOT NULL AND root_outstanding_item_id <> id AND carried_from_outstanding_item_id <> id)
        ),
    CONSTRAINT chk_recon_oi_reversal_pair
        CHECK (
            (classification = 'REVERSAL_UNMATCHED_GL' AND paired_journal_line_id IS NOT NULL AND paired_journal_line_id <> journal_line_id)
            OR (classification <> 'REVERSAL_UNMATCHED_GL' AND paired_journal_line_id IS NULL)
        )
);

CREATE TABLE finance_bank_reconciliation_item_resolutions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    outstanding_item_id UUID NOT NULL UNIQUE,
    resolved_in_session_id UUID NOT NULL,
    resolution_type VARCHAR(20) NOT NULL,
    journal_line_id UUID NOT NULL,
    resolved_amount NUMERIC(18, 2) NOT NULL,
    carried_to_item_id UUID UNIQUE,
    clearing_match_id UUID UNIQUE,
    resolved_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_recon_res_parent_item
        FOREIGN KEY (property_id, bank_account_id, journal_line_id, resolved_amount, outstanding_item_id)
        REFERENCES finance_bank_reconciliation_outstanding_items (property_id, bank_account_id, journal_line_id, item_amount, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_res_session
        FOREIGN KEY (property_id, bank_account_id, resolved_in_session_id)
        REFERENCES finance_bank_reconciliation_sessions (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_res_carried_to
        FOREIGN KEY (property_id, bank_account_id, carried_to_item_id)
        REFERENCES finance_bank_reconciliation_outstanding_items (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_res_clearing_match
        FOREIGN KEY (property_id, bank_account_id, resolved_in_session_id, journal_line_id, resolved_amount, clearing_match_id)
        REFERENCES finance_bank_reconciliation_matches (property_id, bank_account_id, finalized_session_id, journal_line_id, matched_amount, id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_recon_res_amount_positive
        CHECK (resolved_amount > 0.00),
    CONSTRAINT chk_recon_res_type_target
        CHECK (
            (resolution_type = 'CARRIED_FORWARD' AND carried_to_item_id IS NOT NULL AND clearing_match_id IS NULL
                AND carried_to_item_id <> outstanding_item_id)
            OR (resolution_type = 'CLEARED_BY_MATCH' AND clearing_match_id IS NOT NULL AND carried_to_item_id IS NULL)
        )
);

CREATE OR REPLACE FUNCTION fn_prevent_recon_snapshot_mutation()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    RAISE EXCEPTION 'Finalized reconciliation evidence (%) is immutable', COALESCE(OLD.id, NEW.id);
END;
$$;

CREATE TRIGGER trg_immutable_recon_outstanding_items
    BEFORE UPDATE OR DELETE ON finance_bank_reconciliation_outstanding_items
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_recon_snapshot_mutation();

CREATE TRIGGER trg_immutable_recon_item_resolutions
    BEFORE UPDATE OR DELETE ON finance_bank_reconciliation_item_resolutions
    FOR EACH ROW
    EXECUTE FUNCTION fn_prevent_recon_snapshot_mutation();

GRANT SELECT ON finance_bank_reconciliation_outstanding_items TO pms_app;
GRANT SELECT ON finance_bank_reconciliation_item_resolutions TO pms_app;

-- Update V29 session lifecycle trigger: allow DRAFT -> FINALIZED only from privileged non-pms_app context
CREATE OR REPLACE FUNCTION fn_validate_recon_session_lifecycle()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_bank_active BOOLEAN;
    v_bank_currency VARCHAR(3);
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Reconciliation session % cannot be deleted', OLD.id;
    END IF;

    IF TG_OP = 'INSERT' THEN
        IF NEW.status <> 'DRAFT' THEN
            RAISE EXCEPTION 'Reconciliation sessions must be created in DRAFT status (attempted %)', NEW.status;
        END IF;

        SELECT ba.is_active, ba.currency
        INTO v_bank_active, v_bank_currency
        FROM finance_bank_accounts ba
        WHERE ba.id = NEW.bank_account_id
          AND ba.property_id = NEW.property_id
          AND ba.gl_account_id = NEW.gl_account_id;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Bank account % / GL account % not found for property %', NEW.bank_account_id, NEW.gl_account_id, NEW.property_id;
        END IF;

        IF NOT v_bank_active THEN
            RAISE EXCEPTION 'Cannot create reconciliation session for inactive bank account %', NEW.bank_account_id;
        END IF;

        IF NEW.currency <> v_bank_currency THEN
            RAISE EXCEPTION 'Session currency % does not match bank account currency %', NEW.currency, v_bank_currency;
        END IF;

        IF EXISTS (
            SELECT 1
            FROM finance_bank_reconciliation_sessions s
            WHERE s.bank_account_id = NEW.bank_account_id
              AND s.status <> 'CANCELLED'
              AND s.id <> NEW.id
              AND daterange(s.period_start, s.period_end, '[]') && daterange(NEW.period_start, NEW.period_end, '[]')
        ) THEN
            RAISE EXCEPTION 'Reconciliation session period %..% overlaps an existing active session for bank account %',
                NEW.period_start, NEW.period_end, NEW.bank_account_id;
        END IF;

        RETURN NEW;
    END IF;

    IF OLD.status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Reconciliation session % in status % is immutable', OLD.id, OLD.status;
    END IF;

    IF NEW.status = 'FINALIZED' THEN
        IF current_user = 'pms_app' THEN
            RAISE EXCEPTION 'Direct SQL finalization under pms_app is prohibited; use fn_finalize_bank_reconciliation_session';
        END IF;
    ELSIF NEW.status <> 'CANCELLED' THEN
        RAISE EXCEPTION 'DRAFT session % can only transition to CANCELLED or FINALIZED (attempted %)', OLD.id, NEW.status;
    END IF;

    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.property_id IS DISTINCT FROM OLD.property_id
       OR NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id
       OR NEW.gl_account_id IS DISTINCT FROM OLD.gl_account_id
       OR NEW.currency IS DISTINCT FROM OLD.currency
       OR NEW.period_start IS DISTINCT FROM OLD.period_start
       OR NEW.period_end IS DISTINCT FROM OLD.period_end
       OR NEW.statement_opening_balance IS DISTINCT FROM OLD.statement_opening_balance
       OR NEW.statement_closing_balance IS DISTINCT FROM OLD.statement_closing_balance
       OR NEW.idempotency_key IS DISTINCT FROM OLD.idempotency_key
       OR NEW.request_fingerprint IS DISTINCT FROM OLD.request_fingerprint
       OR NEW.notes IS DISTINCT FROM OLD.notes
       OR NEW.created_by IS DISTINCT FROM OLD.created_by
       OR NEW.created_at IS DISTINCT FROM OLD.created_at THEN
        RAISE EXCEPTION 'Immutable fields of reconciliation session % cannot be altered', OLD.id;
    END IF;

    RETURN NEW;
END;
$$;

-- Update V28 match lifecycle trigger: allow DRAFT_CONFIRMED -> FINALIZED only from privileged non-pms_app context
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
            RAISE EXCEPTION 'Reconciliation matches must be created in DRAFT_CONFIRMED status (attempted %)', NEW.status;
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

    IF OLD.status <> 'DRAFT_CONFIRMED' THEN
        RAISE EXCEPTION 'Reconciliation match % in status % is immutable', OLD.id, OLD.status;
    END IF;

    IF NEW.status = 'FINALIZED' THEN
        IF current_user = 'pms_app' THEN
            RAISE EXCEPTION 'Direct SQL match finalization under pms_app is prohibited';
        END IF;
        IF NEW.finalized_session_id IS NULL OR NEW.finalized_at IS NULL THEN
            RAISE EXCEPTION 'FINALIZED match % requires finalized_session_id and finalized_at', OLD.id;
        END IF;
    ELSIF NEW.status <> 'UNMATCHED' THEN
        RAISE EXCEPTION 'DRAFT_CONFIRMED match % can only transition to UNMATCHED or FINALIZED (attempted %)', OLD.id, NEW.status;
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
       OR NEW.confirmed_at IS DISTINCT FROM OLD.confirmed_at THEN
        RAISE EXCEPTION 'Immutable match fields of % cannot be altered', OLD.id;
    END IF;

    IF NEW.status = 'UNMATCHED' AND NEW.finalized_session_id IS NOT NULL THEN
        RAISE EXCEPTION 'UNMATCHED match % cannot reference a finalized session', OLD.id;
    END IF;

    RETURN NEW;
END;
$$;

-- Update V29 draft classification validator to enforce V7 reversal-pair linkage
CREATE OR REPLACE FUNCTION fn_validate_recon_draft_classification()
RETURNS TRIGGER
SET search_path = public, pg_temp
LANGUAGE plpgsql
AS $$
DECLARE
    v_sess_status VARCHAR(20);
    v_period_end DATE;
    v_stmt_dir VARCHAR(10);
    v_stmt_batch_id UUID;
    v_gl_debit NUMERIC(18, 2);
    v_gl_credit NUMERIC(18, 2);
    v_gl_status VARCHAR(20);
    v_gl_acc_date DATE;
    v_gl_entry_id UUID;
    v_gl_rev_of UUID;
    v_gl_rev_by UUID;
    v_p_debit NUMERIC(18, 2);
    v_p_credit NUMERIC(18, 2);
    v_p_status VARCHAR(20);
    v_p_acc_date DATE;
    v_p_entry_id UUID;
    v_p_rev_of UUID;
    v_p_rev_by UUID;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Draft classification % cannot be deleted', OLD.id;
    END IF;

    SELECT s.status, s.period_end
    INTO v_sess_status, v_period_end
    FROM finance_bank_reconciliation_sessions s
    WHERE s.id = NEW.session_id
      AND s.property_id = NEW.property_id
      AND s.bank_account_id = NEW.bank_account_id
      AND s.gl_account_id = NEW.gl_account_id;

    IF NOT FOUND OR v_sess_status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Draft classifications require an active DRAFT session (found %)', v_sess_status;
    END IF;

    IF NEW.source_domain = 'STATEMENT_LINE' THEN
        SELECT sl.direction, sl.import_batch_id
        INTO v_stmt_dir, v_stmt_batch_id
        FROM finance_bank_statement_lines sl
        WHERE sl.id = NEW.statement_line_id;

        IF NOT EXISTS (
            SELECT 1
            FROM finance_bank_reconciliation_session_imports si_claim
            WHERE si_claim.session_id = NEW.session_id
              AND si_claim.import_batch_id = v_stmt_batch_id
              AND si_claim.claim_active = TRUE
        ) THEN
            RAISE EXCEPTION 'Statement line % does not belong to an attached import of session %', NEW.statement_line_id, NEW.session_id;
        END IF;

        IF NEW.classification = 'UNRECORDED_BANK_CREDIT' AND v_stmt_dir <> 'CREDIT' THEN
            RAISE EXCEPTION 'UNRECORDED_BANK_CREDIT requires a CREDIT statement line';
        END IF;
        IF NEW.classification = 'UNRECORDED_BANK_DEBIT' AND v_stmt_dir <> 'DEBIT' THEN
            RAISE EXCEPTION 'UNRECORDED_BANK_DEBIT requires a DEBIT statement line';
        END IF;
    ELSE
        SELECT jl.debit_amount, jl.credit_amount, je.status, je.accounting_date, je.id, je.reversal_of_entry_id, je.reversed_by_entry_id
        INTO v_gl_debit, v_gl_credit, v_gl_status, v_gl_acc_date, v_gl_entry_id, v_gl_rev_of, v_gl_rev_by
        FROM finance_journal_lines jl
        JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
        WHERE jl.id = NEW.journal_line_id;

        IF v_gl_status NOT IN ('POSTED', 'REVERSED') THEN
            RAISE EXCEPTION 'Classified GL line % must belong to a POSTED or REVERSED journal', NEW.journal_line_id;
        END IF;
        IF v_gl_acc_date > v_period_end THEN
            RAISE EXCEPTION 'Classified GL line % accounting date % exceeds session period_end %',
                NEW.journal_line_id, v_gl_acc_date, v_period_end;
        END IF;
        IF NEW.classification = 'DEPOSIT_IN_TRANSIT' AND v_gl_debit <= 0.00 THEN
            RAISE EXCEPTION 'DEPOSIT_IN_TRANSIT requires a positive GL DEBIT line';
        END IF;
        IF NEW.classification = 'UNPRESENTED_PAYMENT' AND v_gl_credit <= 0.00 THEN
            RAISE EXCEPTION 'UNPRESENTED_PAYMENT requires a positive GL CREDIT line';
        END IF;
        IF NEW.classification = 'REVERSAL_UNMATCHED_GL' THEN
            SELECT jl.debit_amount, jl.credit_amount, je.status, je.accounting_date, je.id, je.reversal_of_entry_id, je.reversed_by_entry_id
            INTO v_p_debit, v_p_credit, v_p_status, v_p_acc_date, v_p_entry_id, v_p_rev_of, v_p_rev_by
            FROM finance_journal_lines jl
            JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
            WHERE jl.id = NEW.paired_journal_line_id
              AND jl.property_id = NEW.property_id
              AND jl.account_id = NEW.gl_account_id;

            IF NOT FOUND THEN
                RAISE EXCEPTION 'Paired reversal GL line % not found on GL account %', NEW.paired_journal_line_id, NEW.gl_account_id;
            END IF;
            IF v_p_status NOT IN ('POSTED', 'REVERSED') OR v_p_acc_date > v_period_end THEN
                RAISE EXCEPTION 'Paired reversal GL line % is not eligible within session period_end %', NEW.paired_journal_line_id, v_period_end;
            END IF;
            IF NOT COALESCE(
                (v_gl_rev_by = v_p_entry_id AND v_p_rev_of = v_gl_entry_id)
                OR (v_p_rev_by = v_gl_entry_id AND v_gl_rev_of = v_p_entry_id),
                FALSE
            ) THEN
                RAISE EXCEPTION 'GL lines % and % do not share a valid V7 reversal linkage', NEW.journal_line_id, NEW.paired_journal_line_id;
            END IF;
            IF v_gl_debit <> v_p_credit OR v_gl_credit <> v_p_debit THEN
                RAISE EXCEPTION 'Reversal pair % and % must have exact equal and opposite debit/credit amounts',
                    NEW.journal_line_id, NEW.paired_journal_line_id;
            END IF;
        END IF;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF NEW.id IS DISTINCT FROM OLD.id
           OR NEW.property_id IS DISTINCT FROM OLD.property_id
           OR NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id
           OR NEW.gl_account_id IS DISTINCT FROM OLD.gl_account_id
           OR NEW.session_id IS DISTINCT FROM OLD.session_id
           OR NEW.source_domain IS DISTINCT FROM OLD.source_domain
           OR NEW.statement_line_id IS DISTINCT FROM OLD.statement_line_id
           OR NEW.journal_line_id IS DISTINCT FROM OLD.journal_line_id
           OR NEW.classified_by IS DISTINCT FROM OLD.classified_by
           OR NEW.classified_at IS DISTINCT FROM OLD.classified_at THEN
            RAISE EXCEPTION 'Immutable identity fields of classification % cannot be altered', OLD.id;
        END IF;
        IF NEW.updated_by IS NULL OR char_length(btrim(NEW.updated_by)) = 0 OR NEW.updated_at IS NULL THEN
            RAISE EXCEPTION 'Updating classification % requires nonblank updated_by and updated_at', OLD.id;
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

-- Mandatory Historical Bank GL Cutoff Enforcement
CREATE OR REPLACE FUNCTION fn_enforce_bank_recon_gl_cutoff_entry()
RETURNS TRIGGER
SET search_path = public, pg_temp
LANGUAGE plpgsql
AS $$
DECLARE
    v_cutoff DATE;
BEGIN
    IF NEW.status <> 'POSTED' THEN
        RETURN NEW;
    END IF;

    SELECT MAX(s.period_end)
    INTO v_cutoff
    FROM finance_journal_lines jl
    JOIN finance_bank_accounts ba
      ON ba.property_id = jl.property_id
     AND ba.gl_account_id = jl.account_id
    JOIN finance_bank_reconciliation_sessions s
      ON s.property_id = ba.property_id
     AND s.bank_account_id = ba.id
     AND s.status = 'FINALIZED'
    WHERE jl.journal_entry_id = NEW.id
      AND NEW.accounting_date <= s.period_end;

    IF v_cutoff IS NOT NULL THEN
        RAISE EXCEPTION 'Financial integrity violation: Cannot post bank GL journal % with accounting_date % on or before finalized reconciliation cutoff %',
            NEW.entry_number, NEW.accounting_date, v_cutoff;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_enforce_bank_recon_gl_cutoff_entry
    AFTER INSERT OR UPDATE ON finance_journal_entries
    FOR EACH ROW
    EXECUTE FUNCTION fn_enforce_bank_recon_gl_cutoff_entry();

CREATE OR REPLACE FUNCTION fn_enforce_bank_recon_gl_cutoff_line()
RETURNS TRIGGER
SET search_path = public, pg_temp
LANGUAGE plpgsql
AS $$
DECLARE
    v_status VARCHAR(20);
    v_acc_date DATE;
    v_entry_num VARCHAR(50);
    v_cutoff DATE;
BEGIN
    SELECT je.status, je.accounting_date, je.entry_number
    INTO v_status, v_acc_date, v_entry_num
    FROM finance_journal_entries je
    WHERE je.id = NEW.journal_entry_id;

    IF v_status <> 'POSTED' THEN
        RETURN NEW;
    END IF;

    SELECT MAX(s.period_end)
    INTO v_cutoff
    FROM finance_bank_accounts ba
    JOIN finance_bank_reconciliation_sessions s
      ON s.property_id = ba.property_id
     AND s.bank_account_id = ba.id
     AND s.status = 'FINALIZED'
    WHERE ba.property_id = NEW.property_id
      AND ba.gl_account_id = NEW.account_id
      AND v_acc_date <= s.period_end;

    IF v_cutoff IS NOT NULL THEN
        RAISE EXCEPTION 'Financial integrity violation: Cannot add/modify bank GL line on POSTED entry % (accounting_date %) on or before finalized reconciliation cutoff %',
            v_entry_num, v_acc_date, v_cutoff;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_enforce_bank_recon_gl_cutoff_line
    AFTER INSERT OR UPDATE ON finance_journal_lines
    FOR EACH ROW
    EXECUTE FUNCTION fn_enforce_bank_recon_gl_cutoff_line();

-- Controlled SECURITY DEFINER Finalization Function
CREATE OR REPLACE FUNCTION fn_finalize_bank_reconciliation_session(
    p_property_id UUID,
    p_bank_account_id UUID,
    p_session_id UUID,
    p_idempotency_key VARCHAR,
    p_actor VARCHAR
)
RETURNS BOOLEAN
SECURITY DEFINER
SET search_path = public, pg_temp
LANGUAGE plpgsql
AS $$
DECLARE
    v_actor VARCHAR(100);
    v_idem VARCHAR(128);
    v_bank RECORD;
    v_sess RECORD;
    v_prev RECORD;
    v_imp RECORD;
    v_imp_count INT := 0;
    v_expected_from DATE;
    v_expected_opening NUMERIC(18, 2);
    v_last_to DATE;
    v_last_closing NUMERIC(18, 2);
    v_bad_matches INT;
    v_unclaimed_matches INT;
    v_bad_stmt INT;
    v_unresolved_dup INT;
    v_bad_gl INT;
    v_bad_rev INT;
    v_book_balance NUMERIC(18, 2);
    v_dit_total NUMERIC(18, 2);
    v_unp_total NUMERIC(18, 2);
    v_adj_bank NUMERIC(18, 2);
    v_diff NUMERIC(18, 2);
    v_now TIMESTAMPTZ := CURRENT_TIMESTAMP;
    v_oi RECORD;
    v_clearing_match_id UUID;
    v_draft_class RECORD;
    v_new_oi_id UUID;
    v_audit_payload JSONB;
BEGIN
    -- Only the dedicated, independently credentialed finalization connection may
    -- invoke this SECURITY DEFINER routine. A forged actor supplied via pms_app SQL
    -- must never be sufficient to finalize a financial period.
    IF SESSION_USER <> 'pms_recon' THEN
        RAISE EXCEPTION 'Reconciliation finalization requires the dedicated database role'
            USING ERRCODE = '42501';
    END IF;
    v_idem := btrim(COALESCE(p_idempotency_key, ''));
    IF char_length(v_idem) = 0 OR char_length(v_idem) > 128 THEN
        RAISE EXCEPTION 'Valid finalization idempotency key is required' USING ERRCODE = 'PMS01';
    END IF;
    v_actor := btrim(COALESCE(p_actor, ''));
    IF char_length(v_actor) = 0 OR char_length(v_actor) > 100 THEN
        RAISE EXCEPTION 'Valid finalization actor is required' USING ERRCODE = 'PMS01';
    END IF;

    -- Level 1: Lock property_financial_settings (serializes against V7 FOR SHARE postings/reversals)
    PERFORM 1
    FROM public.property_financial_settings pfs
    WHERE pfs.property_id = p_property_id
    FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Property financial settings not found for property %', p_property_id USING ERRCODE = 'PMS01';
    END IF;

    -- Level 2: Lock finance_bank_accounts
    SELECT ba.id, ba.gl_account_id, ba.currency, ba.is_active
    INTO v_bank
    FROM public.finance_bank_accounts ba
    WHERE ba.id = p_bank_account_id
      AND ba.property_id = p_property_id
    FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Bank account % not found for property %', p_bank_account_id, p_property_id USING ERRCODE = 'PMS01';
    END IF;

    -- Level 3: Lock session
    SELECT *
    INTO v_sess
    FROM public.finance_bank_reconciliation_sessions s
    WHERE s.id = p_session_id
      AND s.property_id = p_property_id
      AND s.bank_account_id = p_bank_account_id
    FOR UPDATE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Reconciliation session % not found for bank account %', p_session_id, p_bank_account_id USING ERRCODE = 'PMS01';
    END IF;

    -- Idempotent replay check
    IF v_sess.status = 'FINALIZED' THEN
        IF v_sess.finalization_idempotency_key = v_idem THEN
            RETURN TRUE;
        END IF;
        RAISE EXCEPTION 'Reconciliation session % is already FINALIZED with a different Idempotency-Key', p_session_id
            USING ERRCODE = '23505';
    END IF;

    IF v_sess.status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Reconciliation session % cannot be finalized from status %', p_session_id, v_sess.status
            USING ERRCODE = '23505';
    END IF;

    IF NOT v_bank.is_active THEN
        RAISE EXCEPTION 'Cannot finalize reconciliation session % for inactive bank account %', p_session_id, p_bank_account_id USING ERRCODE = 'PMS01';
    END IF;

    IF v_sess.gl_account_id <> v_bank.gl_account_id OR v_sess.currency <> v_bank.currency THEN
        RAISE EXCEPTION 'Session % GL account or currency does not match bank account %', p_session_id, p_bank_account_id USING ERRCODE = 'PMS01';
    END IF;

    -- Prior finalized period continuity
    SELECT s.period_end, s.statement_closing_balance
    INTO v_prev
    FROM public.finance_bank_reconciliation_sessions s
    WHERE s.bank_account_id = p_bank_account_id
      AND s.status = 'FINALIZED'
      AND s.id <> p_session_id
    ORDER BY s.period_end DESC
    LIMIT 1;

    IF FOUND THEN
        IF v_sess.period_start <> (v_prev.period_end + 1) THEN
            RAISE EXCEPTION 'Session % period_start % must immediately follow prior finalized period_end %',
                p_session_id, v_sess.period_start, v_prev.period_end USING ERRCODE = 'PMS01';
        END IF;
        IF v_sess.statement_opening_balance <> v_prev.statement_closing_balance THEN
            RAISE EXCEPTION 'Session % statement_opening_balance (%) must equal prior finalized closing (%)',
                p_session_id, v_sess.statement_opening_balance, v_prev.statement_closing_balance USING ERRCODE = 'PMS01';
        END IF;
    END IF;

    -- Validate attached SEALED statement import chain
    v_expected_from := v_sess.period_start;
    v_expected_opening := v_sess.statement_opening_balance;
    FOR v_imp IN
        SELECT si.id, si.status, si.currency, si.statement_from, si.statement_to, si.opening_balance, si.closing_balance
        FROM public.finance_bank_reconciliation_session_imports si_claim
        JOIN public.finance_bank_statement_imports si ON si.id = si_claim.import_batch_id
        WHERE si_claim.session_id = p_session_id
          AND si_claim.claim_active = TRUE
        ORDER BY si.statement_from ASC, si.statement_to ASC, si.id ASC
    LOOP
        v_imp_count := v_imp_count + 1;
        IF v_imp.status <> 'SEALED' OR v_imp.currency <> v_sess.currency THEN
            RAISE EXCEPTION 'Attached import % is not SEALED or has mismatched currency', v_imp.id USING ERRCODE = 'PMS01';
        END IF;
        IF v_imp.statement_from <> v_expected_from THEN
            RAISE EXCEPTION 'Statement coverage gap/overlap at import % (expected %, got %)',
                v_imp.id, v_expected_from, v_imp.statement_from USING ERRCODE = 'PMS01';
        END IF;
        IF v_imp.opening_balance <> v_expected_opening THEN
            RAISE EXCEPTION 'Statement balance continuity mismatch at import % (expected %, got %)',
                v_imp.id, v_expected_opening, v_imp.opening_balance USING ERRCODE = 'PMS01';
        END IF;
        v_expected_from := v_imp.statement_to + 1;
        v_expected_opening := v_imp.closing_balance;
        v_last_to := v_imp.statement_to;
        v_last_closing := v_imp.closing_balance;
    END LOOP;

    IF v_imp_count = 0 OR v_last_to <> v_sess.period_end OR v_last_closing <> v_sess.statement_closing_balance THEN
        RAISE EXCEPTION 'Session % attached statement imports do not continuously cover %..% with closing %',
            p_session_id, v_sess.period_start, v_sess.period_end, v_sess.statement_closing_balance USING ERRCODE = 'PMS01';
    END IF;

    -- Verify all claimed matches are DRAFT_CONFIRMED and valid
    SELECT COUNT(*)
    INTO v_bad_matches
    FROM public.finance_bank_reconciliation_session_matches sm
    JOIN public.finance_bank_reconciliation_matches m ON m.id = sm.match_id
    JOIN public.finance_bank_statement_lines sl ON sl.id = m.statement_line_id
    JOIN public.finance_journal_lines jl ON jl.id = m.journal_line_id
    JOIN public.finance_journal_entries je ON je.id = jl.journal_entry_id
    WHERE sm.session_id = p_session_id
      AND sm.claim_active = TRUE
      AND (
          m.status <> 'DRAFT_CONFIRMED'
          OR je.status NOT IN ('POSTED', 'REVERSED')
          OR je.accounting_date > v_sess.period_end
          OR NOT EXISTS (
              SELECT 1
              FROM public.finance_bank_reconciliation_session_imports si_claim
              WHERE si_claim.session_id = p_session_id
                AND si_claim.claim_active = TRUE
                AND si_claim.import_batch_id = sl.import_batch_id
          )
      );
    IF v_bad_matches > 0 THEN
        RAISE EXCEPTION 'Session % contains invalid or ineligible match claims', p_session_id USING ERRCODE = 'PMS01';
    END IF;

    -- Verify no unclaimed DRAFT_CONFIRMED matches exist on attached statement lines
    SELECT COUNT(*)
    INTO v_unclaimed_matches
    FROM public.finance_bank_reconciliation_session_imports si_claim
    JOIN public.finance_bank_statement_lines sl ON sl.import_batch_id = si_claim.import_batch_id
    JOIN public.finance_bank_reconciliation_matches m ON m.statement_line_id = sl.id
    WHERE si_claim.session_id = p_session_id
      AND si_claim.claim_active = TRUE
      AND m.status = 'DRAFT_CONFIRMED'
      AND NOT EXISTS (
          SELECT 1
          FROM public.finance_bank_reconciliation_session_matches sm
          WHERE sm.session_id = p_session_id
            AND sm.claim_active = TRUE
            AND sm.match_id = m.id
      );
    IF v_unclaimed_matches > 0 THEN
        RAISE EXCEPTION 'Session % has unclaimed active V28 matches on attached statement lines', p_session_id USING ERRCODE = 'PMS01';
    END IF;

    -- Statement line completeness, unposted fees/interest, disputes, and duplicate evidence checks
    SELECT COUNT(*)
    INTO v_bad_stmt
    FROM public.finance_bank_reconciliation_session_imports si_claim
    JOIN public.finance_bank_statement_lines sl ON sl.import_batch_id = si_claim.import_batch_id
    LEFT JOIN public.finance_bank_reconciliation_draft_classifications dc
           ON dc.session_id = si_claim.session_id AND dc.statement_line_id = sl.id
    WHERE si_claim.session_id = p_session_id
      AND si_claim.claim_active = TRUE
      AND NOT EXISTS (
          SELECT 1
          FROM public.finance_bank_reconciliation_session_matches sm
          JOIN public.finance_bank_reconciliation_matches m ON m.id = sm.match_id
          WHERE sm.session_id = p_session_id
            AND sm.claim_active = TRUE
            AND m.statement_line_id = sl.id
            AND m.status = 'DRAFT_CONFIRMED'
      )
      AND (
          dc.id IS NULL
          OR dc.classification IN ('UNRECORDED_BANK_CREDIT', 'UNRECORDED_BANK_DEBIT', 'BANK_ERROR_DISPUTED', 'DUPLICATE_CONFIRMED_IMPORT_ERROR')
      );
    IF v_bad_stmt > 0 THEN
        RAISE EXCEPTION 'Session % has unclassified statement lines, unposted bank fees/interest, or disputed/duplicate errors', p_session_id USING ERRCODE = 'PMS01';
    END IF;

    SELECT COUNT(*)
    INTO v_unresolved_dup
    FROM public.finance_bank_reconciliation_session_imports si_claim
    JOIN public.finance_bank_statement_lines sl ON sl.import_batch_id = si_claim.import_batch_id
    LEFT JOIN public.finance_bank_reconciliation_draft_classifications dc
           ON dc.session_id = si_claim.session_id AND dc.statement_line_id = sl.id
    WHERE si_claim.session_id = p_session_id
      AND si_claim.claim_active = TRUE
      AND (
          SELECT COUNT(*)
          FROM public.finance_bank_statement_lines sl2
          JOIN public.finance_bank_statement_imports si2 ON si2.id = sl2.import_batch_id
          WHERE sl2.property_id = p_property_id
            AND sl2.bank_account_id = p_bank_account_id
            AND si2.status = 'SEALED'
            AND sl2.row_fingerprint = sl.row_fingerprint
      ) > 1
      AND COALESCE(dc.classification, '') <> 'DUPLICATE_CONFIRMED_LEGITIMATE';
    IF v_unresolved_dup > 0 THEN
        RAISE EXCEPTION 'Session % has unresolved duplicate statement evidence warnings', p_session_id USING ERRCODE = 'PMS01';
    END IF;

    -- GL line completeness (excluding previously finalized matches and current session matches)
    SELECT COUNT(*)
    INTO v_bad_gl
    FROM public.finance_journal_lines jl
    JOIN public.finance_journal_entries je ON je.id = jl.journal_entry_id
    LEFT JOIN public.finance_bank_reconciliation_draft_classifications dc
           ON dc.session_id = p_session_id AND dc.journal_line_id = jl.id
    WHERE jl.property_id = p_property_id
      AND jl.account_id = v_bank.gl_account_id
      AND je.status IN ('POSTED', 'REVERSED')
      AND je.accounting_date <= v_sess.period_end
      AND NOT EXISTS (
          SELECT 1
          FROM public.finance_bank_reconciliation_matches m
          WHERE m.journal_line_id = jl.id
            AND m.status = 'FINALIZED'
      )
      AND NOT EXISTS (
          SELECT 1
          FROM public.finance_bank_reconciliation_session_matches sm
          JOIN public.finance_bank_reconciliation_matches m ON m.id = sm.match_id
          WHERE sm.session_id = p_session_id
            AND sm.claim_active = TRUE
            AND m.journal_line_id = jl.id
            AND m.status = 'DRAFT_CONFIRMED'
      )
      AND (
          dc.id IS NULL
          OR dc.classification = 'GL_ERROR_DISPUTED'
      );
    IF v_bad_gl > 0 THEN
        RAISE EXCEPTION 'Session % has unclassified or disputed bank GL journal lines up to %', p_session_id, v_sess.period_end USING ERRCODE = 'PMS01';
    END IF;

    -- Reversal pair symmetry check (every REVERSAL_UNMATCHED_GL must point to a symmetric REVERSAL_UNMATCHED_GL with no active bank match)
    SELECT COUNT(*)
    INTO v_bad_rev
    FROM public.finance_bank_reconciliation_draft_classifications dc1
    WHERE dc1.session_id = p_session_id
      AND dc1.classification = 'REVERSAL_UNMATCHED_GL'
      AND (
          EXISTS (
              SELECT 1
              FROM public.finance_bank_reconciliation_matches m
              WHERE m.journal_line_id IN (dc1.journal_line_id, dc1.paired_journal_line_id)
                AND m.status IN ('DRAFT_CONFIRMED', 'FINALIZED')
          )
          OR NOT EXISTS (
              SELECT 1
              FROM public.finance_bank_reconciliation_draft_classifications dc2
              WHERE dc2.session_id = p_session_id
                AND dc2.classification = 'REVERSAL_UNMATCHED_GL'
                AND dc2.journal_line_id = dc1.paired_journal_line_id
                AND dc2.paired_journal_line_id = dc1.journal_line_id
          )
      );
    IF v_bad_rev > 0 THEN
        RAISE EXCEPTION 'Session % has asymmetric REVERSAL_UNMATCHED_GL pair classifications', p_session_id USING ERRCODE = 'PMS01';
    END IF;

    -- Recompute live GL balance and reconciliation math
    SELECT COALESCE(SUM(jl.debit_amount - jl.credit_amount), 0.00)
    INTO v_book_balance
    FROM public.finance_journal_lines jl
    JOIN public.finance_journal_entries je ON je.id = jl.journal_entry_id
    WHERE jl.property_id = p_property_id
      AND jl.account_id = v_bank.gl_account_id
      AND je.status IN ('POSTED', 'REVERSED')
      AND je.accounting_date <= v_sess.period_end;

    SELECT
        COALESCE(SUM(jl.debit_amount) FILTER (WHERE dc.classification = 'DEPOSIT_IN_TRANSIT'), 0.00),
        COALESCE(SUM(jl.credit_amount) FILTER (WHERE dc.classification = 'UNPRESENTED_PAYMENT'), 0.00)
    INTO v_dit_total, v_unp_total
    FROM public.finance_bank_reconciliation_draft_classifications dc
    JOIN public.finance_journal_lines jl ON jl.id = dc.journal_line_id
    WHERE dc.session_id = p_session_id
      AND dc.source_domain = 'GL_LINE'
      AND NOT EXISTS (
          SELECT 1
          FROM public.finance_bank_reconciliation_session_matches sm
          JOIN public.finance_bank_reconciliation_matches m ON m.id = sm.match_id
          WHERE sm.session_id = p_session_id
            AND sm.claim_active = TRUE
            AND m.journal_line_id = dc.journal_line_id
      );

    v_adj_bank := v_sess.statement_closing_balance + v_dit_total - v_unp_total;
    v_diff := v_adj_bank - v_book_balance;
    IF v_diff <> 0.00 THEN
        RAISE EXCEPTION 'Reconciled difference must be 0.00 to finalize session % (computed %)', p_session_id, v_diff USING ERRCODE = 'PMS01';
    END IF;

    -- Finalize claimed V28 matches
    UPDATE public.finance_bank_reconciliation_matches m
    SET status = 'FINALIZED',
        finalized_at = v_now,
        finalized_session_id = p_session_id
    FROM public.finance_bank_reconciliation_session_matches sm
    WHERE sm.session_id = p_session_id
      AND sm.claim_active = TRUE
      AND m.id = sm.match_id;

    -- Finalize session snapshot
    UPDATE public.finance_bank_reconciliation_sessions s
    SET status = 'FINALIZED',
        finalized_by = v_actor,
        finalized_at = v_now,
        finalization_idempotency_key = v_idem,
        actual_gl_book_balance = v_book_balance,
        verified_deposits_in_transit_total = v_dit_total,
        verified_unpresented_payments_total = v_unp_total,
        adjusted_bank_balance = v_adj_bank,
        reconciled_difference = v_diff
    WHERE s.id = p_session_id;

    -- Process open prior-period outstanding items (either CLEARED_BY_MATCH or CARRIED_FORWARD)
    FOR v_oi IN
        SELECT oi.*
        FROM public.finance_bank_reconciliation_outstanding_items oi
        WHERE oi.property_id = p_property_id
          AND oi.bank_account_id = p_bank_account_id
          AND NOT EXISTS (
              SELECT 1
              FROM public.finance_bank_reconciliation_item_resolutions r
              WHERE r.outstanding_item_id = oi.id
          )
        ORDER BY oi.created_at ASC, oi.id ASC
    LOOP
        SELECT m.id
        INTO v_clearing_match_id
        FROM public.finance_bank_reconciliation_matches m
        WHERE m.finalized_session_id = p_session_id
          AND m.journal_line_id = v_oi.journal_line_id
          AND m.status = 'FINALIZED';

        IF FOUND THEN
            INSERT INTO public.finance_bank_reconciliation_item_resolutions
                (property_id, bank_account_id, outstanding_item_id, resolved_in_session_id, resolution_type,
                 journal_line_id, resolved_amount, clearing_match_id, resolved_at)
            VALUES
                (p_property_id, p_bank_account_id, v_oi.id, p_session_id, 'CLEARED_BY_MATCH',
                 v_oi.journal_line_id, v_oi.item_amount, v_clearing_match_id, v_now);
        ELSE
            SELECT dc.classification, dc.paired_journal_line_id
            INTO v_draft_class
            FROM public.finance_bank_reconciliation_draft_classifications dc
            WHERE dc.session_id = p_session_id
              AND dc.journal_line_id = v_oi.journal_line_id;

            IF NOT FOUND OR v_draft_class.classification <> v_oi.classification
               OR (v_draft_class.paired_journal_line_id IS DISTINCT FROM v_oi.paired_journal_line_id) THEN
                RAISE EXCEPTION 'Prior outstanding item % must be cleared or carried forward with matching classification', v_oi.id USING ERRCODE = 'PMS01';
            END IF;

            v_new_oi_id := gen_random_uuid();
            INSERT INTO public.finance_bank_reconciliation_outstanding_items
                (id, property_id, bank_account_id, gl_account_id, origin_session_id, root_outstanding_item_id,
                 carried_from_outstanding_item_id, journal_line_id, paired_journal_line_id, classification, item_amount, created_at)
            VALUES
                (v_new_oi_id, p_property_id, p_bank_account_id, v_bank.gl_account_id, p_session_id, v_oi.root_outstanding_item_id,
                 v_oi.id, v_oi.journal_line_id, v_oi.paired_journal_line_id, v_oi.classification, v_oi.item_amount, v_now);

            INSERT INTO public.finance_bank_reconciliation_item_resolutions
                (property_id, bank_account_id, outstanding_item_id, resolved_in_session_id, resolution_type,
                 journal_line_id, resolved_amount, carried_to_item_id, resolved_at)
            VALUES
                (p_property_id, p_bank_account_id, v_oi.id, p_session_id, 'CARRIED_FORWARD',
                 v_oi.journal_line_id, v_oi.item_amount, v_new_oi_id, v_now);
        END IF;
    END LOOP;

    -- Insert newly originated outstanding items for this session
    FOR v_draft_class IN
        SELECT dc.journal_line_id,
               dc.paired_journal_line_id,
               dc.classification,
               CASE
                   WHEN dc.classification = 'DEPOSIT_IN_TRANSIT' THEN jl.debit_amount
                   WHEN dc.classification = 'UNPRESENTED_PAYMENT' THEN jl.credit_amount
                   ELSE GREATEST(jl.debit_amount, jl.credit_amount)
               END AS amt
        FROM public.finance_bank_reconciliation_draft_classifications dc
        JOIN public.finance_journal_lines jl ON jl.id = dc.journal_line_id
        WHERE dc.session_id = p_session_id
          AND dc.source_domain = 'GL_LINE'
          AND dc.classification IN ('DEPOSIT_IN_TRANSIT', 'UNPRESENTED_PAYMENT', 'REVERSAL_UNMATCHED_GL')
          AND NOT EXISTS (
              SELECT 1
              FROM public.finance_bank_reconciliation_matches m
              WHERE m.journal_line_id = dc.journal_line_id
                AND m.status IN ('DRAFT_CONFIRMED', 'FINALIZED')
          )
          AND NOT EXISTS (
              SELECT 1
              FROM public.finance_bank_reconciliation_outstanding_items oi_existing
              WHERE oi_existing.origin_session_id = p_session_id
                AND oi_existing.journal_line_id = dc.journal_line_id
          )
        ORDER BY dc.classified_at ASC, dc.id ASC
    LOOP
        v_new_oi_id := gen_random_uuid();
        INSERT INTO public.finance_bank_reconciliation_outstanding_items
            (id, property_id, bank_account_id, gl_account_id, origin_session_id, root_outstanding_item_id,
             carried_from_outstanding_item_id, journal_line_id, paired_journal_line_id, classification, item_amount, created_at)
        VALUES
            (v_new_oi_id, p_property_id, p_bank_account_id, v_bank.gl_account_id, p_session_id, v_new_oi_id,
             NULL, v_draft_class.journal_line_id, v_draft_class.paired_journal_line_id, v_draft_class.classification, v_draft_class.amt, v_now);
    END LOOP;

    -- Atomic immutable audit event
    v_audit_payload := jsonb_build_object(
        'sessionId', p_session_id,
        'bankAccountId', p_bank_account_id,
        'glAccountId', v_bank.gl_account_id,
        'periodStart', v_sess.period_start,
        'periodEnd', v_sess.period_end,
        'statementClosingBalance', v_sess.statement_closing_balance,
        'actualGlBookBalance', v_book_balance,
        'verifiedDepositsInTransitTotal', v_dit_total,
        'verifiedUnpresentedPaymentsTotal', v_unp_total,
        'adjustedBankBalance', v_adj_bank,
        'reconciledDifference', v_diff,
        'finalizationIdempotencyKey', v_idem,
        'finalizedBy', v_actor,
        'dbUser', current_user,
        'sessionUser', session_user
    );

    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (p_property_id, 'BANK_RECONCILIATION_SESSION_FINALIZED', 'BANK_RECONCILIATION_SESSION', p_session_id, v_audit_payload, v_actor);

    RETURN FALSE;
END;
$$;

-- pms_app intentionally has no execution path; this closes the direct-SQL bypass.
REVOKE ALL ON FUNCTION fn_finalize_bank_reconciliation_session(UUID, UUID, UUID, VARCHAR, VARCHAR)
    FROM PUBLIC, pms_app, pms_auth, pms_finance_admin;
GRANT EXECUTE ON FUNCTION fn_finalize_bank_reconciliation_session(UUID, UUID, UUID, VARCHAR, VARCHAR)
    TO pms_recon;
