-- V32: narrowly scoped audit writer for reconciliation draft operations.
-- Avoids granting generic finance_audit_events INSERT to pms_app.
CREATE OR REPLACE FUNCTION fn_record_reconciliation_draft_audit(
    p_property_id UUID,
    p_event_type VARCHAR,
    p_aggregate_type VARCHAR,
    p_aggregate_id UUID,
    p_payload JSONB,
    p_actor VARCHAR
)
RETURNS VOID
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_status VARCHAR(30);
    v_actor VARCHAR(100) := btrim(COALESCE(p_actor, ''));
BEGIN
    IF SESSION_USER <> 'pms_app' THEN
        RAISE EXCEPTION 'Reconciliation draft audit writer requires application role'
            USING ERRCODE = '42501';
    END IF;

    IF v_actor = '' OR char_length(v_actor) > 100 OR p_payload IS NULL THEN
        RAISE EXCEPTION 'Valid reconciliation audit actor and payload are required'
            USING ERRCODE = 'PMS01';
    END IF;

    IF p_aggregate_type = 'BANK_RECONCILIATION_MATCH'
       AND p_event_type IN (
           'BANK_RECONCILIATION_MATCH_CONFIRMED',
           'BANK_RECONCILIATION_MATCH_UNMATCHED'
       ) THEN
        SELECT m.status INTO v_status
        FROM public.finance_bank_reconciliation_matches m
        WHERE m.id = p_aggregate_id AND m.property_id = p_property_id;
        IF NOT FOUND OR
           (p_event_type = 'BANK_RECONCILIATION_MATCH_CONFIRMED' AND v_status <> 'DRAFT_CONFIRMED') OR
           (p_event_type = 'BANK_RECONCILIATION_MATCH_UNMATCHED' AND v_status <> 'UNMATCHED') THEN
            RAISE EXCEPTION 'Reconciliation match is not in required audited state'
                USING ERRCODE = 'PMS01';
        END IF;
    ELSIF p_aggregate_type = 'BANK_RECONCILIATION_SESSION'
       AND p_event_type IN (
           'BANK_RECONCILIATION_SESSION_CREATED',
           'BANK_RECONCILIATION_SESSION_IMPORT_ATTACHED',
           'BANK_RECONCILIATION_SESSION_MATCH_ATTACHED',
           'BANK_RECONCILIATION_SESSION_CANCELLED'
       ) THEN
        SELECT s.status INTO v_status
        FROM public.finance_bank_reconciliation_sessions s
        WHERE s.id = p_aggregate_id AND s.property_id = p_property_id;
        IF NOT FOUND OR
           (p_event_type = 'BANK_RECONCILIATION_SESSION_CANCELLED' AND v_status <> 'CANCELLED') OR
           (p_event_type <> 'BANK_RECONCILIATION_SESSION_CANCELLED' AND v_status <> 'DRAFT') THEN
            RAISE EXCEPTION 'Reconciliation session is not in required audited state'
                USING ERRCODE = 'PMS01';
        END IF;
    ELSE
        RAISE EXCEPTION 'Reconciliation audit event type or aggregate type is not permitted'
            USING ERRCODE = '42501';
    END IF;

    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (p_property_id, p_event_type, p_aggregate_type, p_aggregate_id, p_payload, v_actor);
END;
$$;

REVOKE ALL ON FUNCTION fn_record_reconciliation_draft_audit(
    UUID, VARCHAR, VARCHAR, UUID, JSONB, VARCHAR
) FROM PUBLIC, pms_auth, pms_recon, pms_finance_admin;

GRANT EXECUTE ON FUNCTION fn_record_reconciliation_draft_audit(
    UUID, VARCHAR, VARCHAR, UUID, JSONB, VARCHAR
) TO pms_app;
