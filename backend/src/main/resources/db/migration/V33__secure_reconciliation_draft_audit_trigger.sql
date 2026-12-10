-- V33: execute the V29 audit trigger as its migration owner so append-only
-- finance audit rows can be inserted without granting pms_app general INSERT.
-- Preserve the original login identity as dbUser using SESSION_USER.
CREATE OR REPLACE FUNCTION fn_audit_recon_draft_classification()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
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
        'dbUser', SESSION_USER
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
REVOKE ALL ON FUNCTION fn_audit_recon_draft_classification() FROM PUBLIC;
