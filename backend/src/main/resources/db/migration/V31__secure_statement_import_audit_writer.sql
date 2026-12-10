-- V31: tightly scoped audit writer for sealed bank statement imports.
-- Fixes V27's direct audit-table INSERT under pms_app without granting it
-- general-purpose INSERT/UPDATE/DELETE rights on financial audit events.
CREATE OR REPLACE FUNCTION fn_record_sealed_statement_import_audit(
    p_property_id UUID,
    p_import_batch_id UUID,
    p_actor VARCHAR
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_batch RECORD;
    v_count INTEGER;
    v_credits NUMERIC(18, 2);
    v_debits NUMERIC(18, 2);
    v_actor VARCHAR(100) := btrim(COALESCE(p_actor, ''));
BEGIN
    IF SESSION_USER <> 'pms_app' THEN
        RAISE EXCEPTION 'Statement import audit writer requires application role'
            USING ERRCODE = '42501';
    END IF;
    IF v_actor = '' OR char_length(v_actor) > 100 THEN
        RAISE EXCEPTION 'Statement import audit actor is required'
            USING ERRCODE = 'PMS01';
    END IF;

    SELECT b.*
    INTO v_batch
    FROM public.finance_bank_statement_imports b
    WHERE b.property_id = p_property_id
      AND b.id = p_import_batch_id
    FOR UPDATE;

    IF NOT FOUND OR v_batch.status <> 'SEALED'
       OR v_batch.imported_by <> v_actor THEN
        RAISE EXCEPTION 'Sealed statement import and matching actor required'
            USING ERRCODE = 'PMS01';
    END IF;

    -- Locking the batch serializes concurrent attempts to append an audit event.
    IF EXISTS (
        SELECT 1 FROM public.finance_audit_events a
        WHERE a.property_id = p_property_id
          AND a.aggregate_type = 'BANK_STATEMENT_IMPORT'
          AND a.aggregate_id = p_import_batch_id
          AND a.event_type = 'BANK_STATEMENT_IMPORT_SEALED'
    ) THEN
        RETURN;
    END IF;

    SELECT COUNT(*)::INTEGER,
           COALESCE(SUM(l.amount) FILTER (WHERE l.direction = 'CREDIT'), 0.00),
           COALESCE(SUM(l.amount) FILTER (WHERE l.direction = 'DEBIT'), 0.00)
    INTO v_count, v_credits, v_debits
    FROM public.finance_bank_statement_lines l
    WHERE l.property_id = p_property_id
      AND l.bank_account_id = v_batch.bank_account_id
      AND l.import_batch_id = p_import_batch_id;

    IF v_count <> v_batch.line_count THEN
        RAISE EXCEPTION 'Sealed statement import line count mismatch'
            USING ERRCODE = 'PMS01';
    END IF;

    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES (
        p_property_id,
        'BANK_STATEMENT_IMPORT_SEALED',
        'BANK_STATEMENT_IMPORT',
        p_import_batch_id,
        jsonb_build_object(
            'bankAccountId', v_batch.bank_account_id::text,
            'importBatchId', v_batch.id::text,
            'importSource', v_batch.import_source,
            'statementFrom', v_batch.statement_from::text,
            'statementTo', v_batch.statement_to::text,
            'currency', v_batch.currency,
            'openingBalance', v_batch.opening_balance::text,
            'closingBalance', v_batch.closing_balance::text,
            'totalCredits', v_credits::text,
            'totalDebits', v_debits::text,
            'lineCount', v_batch.line_count
        ),
        v_actor
    );
END;
$$;

REVOKE ALL ON FUNCTION fn_record_sealed_statement_import_audit(UUID, UUID, VARCHAR)
    FROM PUBLIC, pms_auth, pms_recon, pms_finance_admin;
GRANT EXECUTE ON FUNCTION fn_record_sealed_statement_import_audit(UUID, UUID, VARCHAR)
    TO pms_app;
