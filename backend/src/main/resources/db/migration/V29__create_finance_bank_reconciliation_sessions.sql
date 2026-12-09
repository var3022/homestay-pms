-- Step 3.4.3.13B.22E.2: V29 Reconciliation Draft Sessions and Evidence Ownership
-- Forward-only migration: introduces draft-only reconciliation sessions, statement-import claims,
-- draft-match claims, and auditable draft classifications/duplicate dispositions.
-- V29 strictly prohibits FINALIZING/FINALIZED states, finalized snapshots, clearing tables, and GL postings.

ALTER TABLE finance_bank_reconciliation_matches
    ADD CONSTRAINT uq_recon_matches_property_bank_id
    UNIQUE (property_id, bank_account_id, id);

CREATE TABLE finance_bank_reconciliation_sessions (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    gl_account_id UUID NOT NULL,
    currency VARCHAR(3) NOT NULL,
    period_start DATE NOT NULL,
    period_end DATE NOT NULL,
    statement_opening_balance NUMERIC(18, 2) NOT NULL,
    statement_closing_balance NUMERIC(18, 2) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    idempotency_key VARCHAR(128) NOT NULL,
    request_fingerprint CHAR(64) NOT NULL,
    notes VARCHAR(500),
    created_by VARCHAR(100) NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    cancelled_by VARCHAR(100),
    cancelled_at TIMESTAMPTZ,
    cancel_reason VARCHAR(255),

    CONSTRAINT uq_recon_sessions_property_bank_id
        UNIQUE (property_id, bank_account_id, id),
    CONSTRAINT uq_recon_sessions_idempotency
        UNIQUE (property_id, bank_account_id, idempotency_key),
    CONSTRAINT fk_recon_sessions_bank_account
        FOREIGN KEY (property_id, bank_account_id, gl_account_id)
        REFERENCES finance_bank_accounts (property_id, id, gl_account_id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_recon_sessions_dates
        CHECK (period_start <= period_end),
    CONSTRAINT chk_recon_sessions_currency
        CHECK (currency ~ '^[A-Z]{3}$'),
    CONSTRAINT chk_recon_sessions_status
        CHECK (status IN ('DRAFT', 'CANCELLED')),
    CONSTRAINT chk_recon_sessions_idempotency_not_blank
        CHECK (char_length(btrim(idempotency_key)) > 0),
    CONSTRAINT chk_recon_sessions_fingerprint
        CHECK (request_fingerprint ~ '^[0-9a-f]{64}$'),
    CONSTRAINT chk_recon_sessions_created_by_not_blank
        CHECK (char_length(btrim(created_by)) > 0),
    CONSTRAINT chk_recon_sessions_lifecycle
        CHECK (
            (status = 'DRAFT' AND cancelled_at IS NULL AND cancelled_by IS NULL AND cancel_reason IS NULL)
            OR (status = 'CANCELLED' AND cancelled_at IS NOT NULL AND char_length(btrim(cancelled_by)) > 0 AND char_length(btrim(cancel_reason)) > 0)
        )
);

CREATE UNIQUE INDEX uq_recon_session_single_draft
    ON finance_bank_reconciliation_sessions (bank_account_id)
    WHERE status = 'DRAFT';

CREATE INDEX idx_recon_sessions_account_period
    ON finance_bank_reconciliation_sessions (property_id, bank_account_id, period_end DESC, id ASC);

CREATE TABLE finance_bank_reconciliation_session_imports (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    session_id UUID NOT NULL,
    import_batch_id UUID NOT NULL,
    claim_active BOOLEAN NOT NULL DEFAULT TRUE,
    attached_by VARCHAR(100) NOT NULL,
    attached_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_recon_session_imports_session
        FOREIGN KEY (property_id, bank_account_id, session_id)
        REFERENCES finance_bank_reconciliation_sessions (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_session_imports_batch
        FOREIGN KEY (property_id, bank_account_id, import_batch_id)
        REFERENCES finance_bank_statement_imports (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_recon_session_imports_actor_not_blank
        CHECK (char_length(btrim(attached_by)) > 0)
);

CREATE UNIQUE INDEX uq_recon_session_import_active
    ON finance_bank_reconciliation_session_imports (import_batch_id)
    WHERE claim_active = TRUE;

CREATE UNIQUE INDEX uq_recon_session_import_session_batch
    ON finance_bank_reconciliation_session_imports (session_id, import_batch_id)
    WHERE claim_active = TRUE;

CREATE TABLE finance_bank_reconciliation_session_matches (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    session_id UUID NOT NULL,
    match_id UUID NOT NULL,
    claim_active BOOLEAN NOT NULL DEFAULT TRUE,
    attached_by VARCHAR(100) NOT NULL,
    attached_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_recon_session_matches_session
        FOREIGN KEY (property_id, bank_account_id, session_id)
        REFERENCES finance_bank_reconciliation_sessions (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_session_matches_match
        FOREIGN KEY (property_id, bank_account_id, match_id)
        REFERENCES finance_bank_reconciliation_matches (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_recon_session_matches_actor_not_blank
        CHECK (char_length(btrim(attached_by)) > 0)
);

CREATE UNIQUE INDEX uq_recon_session_match_active
    ON finance_bank_reconciliation_session_matches (match_id)
    WHERE claim_active = TRUE;

CREATE INDEX idx_recon_session_matches_session
    ON finance_bank_reconciliation_session_matches (session_id, claim_active, attached_at ASC, id ASC);

CREATE TABLE finance_bank_reconciliation_draft_classifications (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    gl_account_id UUID NOT NULL,
    session_id UUID NOT NULL,
    source_domain VARCHAR(20) NOT NULL,
    statement_line_id UUID,
    journal_line_id UUID,
    classification VARCHAR(40) NOT NULL,
    notes VARCHAR(500) NOT NULL,
    classified_by VARCHAR(100) NOT NULL,
    classified_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_by VARCHAR(100),
    updated_at TIMESTAMPTZ,

    CONSTRAINT fk_recon_draft_class_session
        FOREIGN KEY (property_id, bank_account_id, session_id)
        REFERENCES finance_bank_reconciliation_sessions (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_draft_class_bank
        FOREIGN KEY (property_id, bank_account_id, gl_account_id)
        REFERENCES finance_bank_accounts (property_id, id, gl_account_id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_draft_class_stmt_line
        FOREIGN KEY (property_id, bank_account_id, statement_line_id)
        REFERENCES finance_bank_statement_lines (property_id, bank_account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT fk_recon_draft_class_gl_line
        FOREIGN KEY (property_id, gl_account_id, journal_line_id)
        REFERENCES finance_journal_lines (property_id, account_id, id)
        ON DELETE RESTRICT,
    CONSTRAINT chk_recon_draft_class_domain_target
        CHECK (
            (source_domain = 'GL_LINE' AND journal_line_id IS NOT NULL AND statement_line_id IS NULL
                AND classification IN ('DEPOSIT_IN_TRANSIT', 'UNPRESENTED_PAYMENT', 'REVERSAL_UNMATCHED_GL', 'GL_ERROR_DISPUTED'))
            OR (source_domain = 'STATEMENT_LINE' AND statement_line_id IS NOT NULL AND journal_line_id IS NULL
                AND classification IN ('UNRECORDED_BANK_CREDIT', 'UNRECORDED_BANK_DEBIT', 'BANK_ERROR_DISPUTED',
                                       'DUPLICATE_CONFIRMED_LEGITIMATE', 'DUPLICATE_CONFIRMED_IMPORT_ERROR'))
        ),
    CONSTRAINT chk_recon_draft_class_notes_not_blank
        CHECK (char_length(btrim(notes)) > 0),
    CONSTRAINT chk_recon_draft_class_actor_not_blank
        CHECK (char_length(btrim(classified_by)) > 0)
);

CREATE UNIQUE INDEX uq_recon_draft_class_stmt
    ON finance_bank_reconciliation_draft_classifications (session_id, statement_line_id)
    WHERE statement_line_id IS NOT NULL;

CREATE UNIQUE INDEX uq_recon_draft_class_gl
    ON finance_bank_reconciliation_draft_classifications (session_id, journal_line_id)
    WHERE journal_line_id IS NOT NULL;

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
            RAISE EXCEPTION 'V29 reconciliation sessions must be created in DRAFT status (attempted %)', NEW.status;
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

    -- TG_OP = 'UPDATE'
    IF OLD.status <> 'DRAFT' THEN
        RAISE EXCEPTION 'Reconciliation session % in status % is immutable', OLD.id, OLD.status;
    END IF;

    IF NEW.status <> 'CANCELLED' THEN
        RAISE EXCEPTION 'In V29, DRAFT session % can only transition to CANCELLED (attempted %)', OLD.id, NEW.status;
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

CREATE TRIGGER trg_validate_recon_session_lifecycle
    BEFORE INSERT OR UPDATE OR DELETE ON finance_bank_reconciliation_sessions
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_recon_session_lifecycle();

CREATE OR REPLACE FUNCTION fn_validate_recon_session_import_claim()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_sess_status VARCHAR(20);
    v_sess_currency VARCHAR(3);
    v_period_start DATE;
    v_period_end DATE;
    v_imp_status VARCHAR(20);
    v_imp_currency VARCHAR(3);
    v_stmt_from DATE;
    v_stmt_to DATE;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Reconciliation session import claim % cannot be deleted', OLD.id;
    END IF;

    SELECT s.status, s.currency, s.period_start, s.period_end
    INTO v_sess_status, v_sess_currency, v_period_start, v_period_end
    FROM finance_bank_reconciliation_sessions s
    WHERE s.id = NEW.session_id
      AND s.property_id = NEW.property_id
      AND s.bank_account_id = NEW.bank_account_id;

    IF TG_OP = 'INSERT' THEN
        IF NOT FOUND OR v_sess_status <> 'DRAFT' THEN
            RAISE EXCEPTION 'Import claims can only be added to a DRAFT session (found %)', v_sess_status;
        END IF;

        IF NEW.claim_active IS DISTINCT FROM TRUE THEN
            RAISE EXCEPTION 'New session import claim must start with claim_active = TRUE';
        END IF;

        SELECT si.status, si.currency, si.statement_from, si.statement_to
        INTO v_imp_status, v_imp_currency, v_stmt_from, v_stmt_to
        FROM finance_bank_statement_imports si
        WHERE si.id = NEW.import_batch_id
          AND si.property_id = NEW.property_id
          AND si.bank_account_id = NEW.bank_account_id;

        IF NOT FOUND OR v_imp_status <> 'SEALED' THEN
            RAISE EXCEPTION 'Statement import % must exist in SEALED status', NEW.import_batch_id;
        END IF;

        IF v_imp_currency <> v_sess_currency THEN
            RAISE EXCEPTION 'Statement import currency % does not match session currency %', v_imp_currency, v_sess_currency;
        END IF;

        IF v_stmt_from < v_period_start OR v_stmt_to > v_period_end THEN
            RAISE EXCEPTION 'Statement import range %..% falls outside session period %..%',
                v_stmt_from, v_stmt_to, v_period_start, v_period_end;
        END IF;

        IF EXISTS (
            SELECT 1
            FROM finance_bank_reconciliation_session_imports si_claim
            JOIN finance_bank_statement_imports si2 ON si2.id = si_claim.import_batch_id
            WHERE si_claim.session_id = NEW.session_id
              AND si_claim.claim_active = TRUE
              AND si_claim.import_batch_id <> NEW.import_batch_id
              AND daterange(si2.statement_from, si2.statement_to, '[]') && daterange(v_stmt_from, v_stmt_to, '[]')
        ) THEN
            RAISE EXCEPTION 'Statement import % (%..%) overlaps an already attached import in session %',
                NEW.import_batch_id, v_stmt_from, v_stmt_to, NEW.session_id;
        END IF;

        RETURN NEW;
    END IF;

    -- TG_OP = 'UPDATE'
    IF OLD.claim_active = FALSE THEN
        RAISE EXCEPTION 'Released import claim % is immutable', OLD.id;
    END IF;

    IF NEW.claim_active <> FALSE THEN
        RAISE EXCEPTION 'Import claim % cannot be modified except to release on cancellation', OLD.id;
    END IF;

    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.property_id IS DISTINCT FROM OLD.property_id
       OR NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id
       OR NEW.session_id IS DISTINCT FROM OLD.session_id
       OR NEW.import_batch_id IS DISTINCT FROM OLD.import_batch_id
       OR NEW.attached_by IS DISTINCT FROM OLD.attached_by
       OR NEW.attached_at IS DISTINCT FROM OLD.attached_at THEN
        RAISE EXCEPTION 'Immutable fields of import claim % cannot be altered', OLD.id;
    END IF;

    IF v_sess_status <> 'CANCELLED' THEN
        RAISE EXCEPTION 'Import claim % cannot be released while session % has status %', OLD.id, OLD.session_id, v_sess_status;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_validate_recon_session_import_claim
    BEFORE INSERT OR UPDATE OR DELETE ON finance_bank_reconciliation_session_imports
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_recon_session_import_claim();

CREATE OR REPLACE FUNCTION fn_validate_recon_session_match_claim()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_sess_status VARCHAR(20);
    v_period_end DATE;
    v_match_status VARCHAR(20);
    v_stmt_line_id UUID;
    v_journal_line_id UUID;
    v_import_batch_id UUID;
    v_accounting_date DATE;
BEGIN
    IF TG_OP = 'DELETE' THEN
        RAISE EXCEPTION 'Reconciliation session match claim % cannot be deleted', OLD.id;
    END IF;

    SELECT s.status, s.period_end
    INTO v_sess_status, v_period_end
    FROM finance_bank_reconciliation_sessions s
    WHERE s.id = NEW.session_id
      AND s.property_id = NEW.property_id
      AND s.bank_account_id = NEW.bank_account_id;

    IF TG_OP = 'INSERT' THEN
        IF NOT FOUND OR v_sess_status <> 'DRAFT' THEN
            RAISE EXCEPTION 'Match claims can only be added to a DRAFT session (found %)', v_sess_status;
        END IF;

        IF NEW.claim_active IS DISTINCT FROM TRUE THEN
            RAISE EXCEPTION 'New session match claim must start with claim_active = TRUE';
        END IF;

        SELECT m.status, m.statement_line_id, m.journal_line_id
        INTO v_match_status, v_stmt_line_id, v_journal_line_id
        FROM finance_bank_reconciliation_matches m
        WHERE m.id = NEW.match_id
          AND m.property_id = NEW.property_id
          AND m.bank_account_id = NEW.bank_account_id;

        IF NOT FOUND OR v_match_status <> 'DRAFT_CONFIRMED' THEN
            RAISE EXCEPTION 'Match % must be in DRAFT_CONFIRMED status', NEW.match_id;
        END IF;

        SELECT sl.import_batch_id
        INTO v_import_batch_id
        FROM finance_bank_statement_lines sl
        WHERE sl.id = v_stmt_line_id;

        IF NOT EXISTS (
            SELECT 1
            FROM finance_bank_reconciliation_session_imports si_claim
            WHERE si_claim.session_id = NEW.session_id
              AND si_claim.import_batch_id = v_import_batch_id
              AND si_claim.claim_active = TRUE
        ) THEN
            RAISE EXCEPTION 'Match % statement import % is not attached to session %', NEW.match_id, v_import_batch_id, NEW.session_id;
        END IF;

        SELECT je.accounting_date
        INTO v_accounting_date
        FROM finance_journal_lines jl
        JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
        WHERE jl.id = v_journal_line_id;

        IF v_accounting_date > v_period_end THEN
            RAISE EXCEPTION 'Match % journal accounting date % exceeds session period_end %', NEW.match_id, v_accounting_date, v_period_end;
        END IF;

        RETURN NEW;
    END IF;

    -- TG_OP = 'UPDATE'
    IF OLD.claim_active = FALSE THEN
        RAISE EXCEPTION 'Released match claim % is immutable', OLD.id;
    END IF;

    IF NEW.claim_active <> FALSE THEN
        RAISE EXCEPTION 'Match claim % cannot be modified except to release', OLD.id;
    END IF;

    IF NEW.id IS DISTINCT FROM OLD.id
       OR NEW.property_id IS DISTINCT FROM OLD.property_id
       OR NEW.bank_account_id IS DISTINCT FROM OLD.bank_account_id
       OR NEW.session_id IS DISTINCT FROM OLD.session_id
       OR NEW.match_id IS DISTINCT FROM OLD.match_id
       OR NEW.attached_by IS DISTINCT FROM OLD.attached_by
       OR NEW.attached_at IS DISTINCT FROM OLD.attached_at THEN
        RAISE EXCEPTION 'Immutable fields of match claim % cannot be altered', OLD.id;
    END IF;

    SELECT m.status INTO v_match_status
    FROM finance_bank_reconciliation_matches m
    WHERE m.id = OLD.match_id;

    IF v_sess_status <> 'CANCELLED' AND v_match_status <> 'UNMATCHED' THEN
        RAISE EXCEPTION 'Match claim % cannot be released while session is % and match is %',
            OLD.id, v_sess_status, v_match_status;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_validate_recon_session_match_claim
    BEFORE INSERT OR UPDATE OR DELETE ON finance_bank_reconciliation_session_matches
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_recon_session_match_claim();

CREATE OR REPLACE FUNCTION fn_validate_recon_draft_classification()
RETURNS TRIGGER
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
        SELECT jl.debit_amount, jl.credit_amount, je.status, je.accounting_date
        INTO v_gl_debit, v_gl_credit, v_gl_status, v_gl_acc_date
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

CREATE TRIGGER trg_validate_recon_draft_classification
    BEFORE INSERT OR UPDATE OR DELETE ON finance_bank_reconciliation_draft_classifications
    FOR EACH ROW
    EXECUTE FUNCTION fn_validate_recon_draft_classification();

CREATE OR REPLACE FUNCTION fn_audit_recon_draft_classification()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_target_id UUID;
    v_actor VARCHAR(100);
    v_payload JSONB;
BEGIN
    IF TG_OP = 'UPDATE'
       AND NEW.classification IS NOT DISTINCT FROM OLD.classification
       AND NEW.notes IS NOT DISTINCT FROM OLD.notes THEN
        RETURN NEW;
    END IF;

    v_target_id := COALESCE(NEW.statement_line_id, NEW.journal_line_id);
    v_actor := COALESCE(NULLIF(btrim(NEW.updated_by), ''), NEW.classified_by);

    v_payload := jsonb_build_object(
        'classificationId', NEW.id,
        'sessionId', NEW.session_id,
        'sourceDomain', NEW.source_domain,
        'targetId', v_target_id,
        'classification', NEW.classification,
        'notes', NEW.notes,
        'dbUser', current_user
    );

    IF TG_OP = 'UPDATE' THEN
        v_payload := v_payload || jsonb_build_object(
            'previousClassification', OLD.classification,
            'previousNotes', OLD.notes
        );
    END IF;

    INSERT INTO finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (NEW.property_id, 'BANK_RECONCILIATION_DRAFT_CLASSIFICATION_SAVED', 'BANK_RECONCILIATION_SESSION', NEW.session_id, v_payload, v_actor);

    RETURN NEW;
END;
$$;

CREATE TRIGGER trg_audit_recon_draft_classification
    AFTER INSERT OR UPDATE ON finance_bank_reconciliation_draft_classifications
    FOR EACH ROW
    EXECUTE FUNCTION fn_audit_recon_draft_classification();

GRANT SELECT, INSERT, UPDATE ON finance_bank_reconciliation_sessions TO pms_app;
GRANT SELECT, INSERT, UPDATE ON finance_bank_reconciliation_session_imports TO pms_app;
GRANT SELECT, INSERT, UPDATE ON finance_bank_reconciliation_session_matches TO pms_app;
GRANT SELECT, INSERT, UPDATE ON finance_bank_reconciliation_draft_classifications TO pms_app;
