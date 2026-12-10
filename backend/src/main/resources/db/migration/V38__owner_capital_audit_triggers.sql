-- V38: database-owned, append-only audit events for the two owner-capital workflows.
-- Production migration is NOT authorized; validated only on disposable CI database.
-- Security: only pms_admin owns these SECURITY DEFINER functions; app roles do not
-- receive EXECUTE privilege. They run automatically from validated table INSERTs.

CREATE OR REPLACE FUNCTION fn_v38_audit_property_owner_insert()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (NEW.property_id,
         'PROPERTY_OWNER_REGISTERED',
         'PROPERTY_OWNER',
         NEW.id,
         jsonb_build_object(
             'ownerId', NEW.id::text,
             'ownerName', NEW.owner_name,
             'active', NEW.is_active
         ),
         NEW.created_by);
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION fn_v38_audit_property_owner_insert() FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v38_audit_property_owner_insert
AFTER INSERT ON public.property_owners
FOR EACH ROW EXECUTE FUNCTION fn_v38_audit_property_owner_insert();

CREATE OR REPLACE FUNCTION fn_v38_audit_capital_contribution_insert()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_owner_name VARCHAR(150);
    v_journal_number VARCHAR(50);
BEGIN
    SELECT po.owner_name INTO STRICT v_owner_name
    FROM public.property_owners po
    WHERE po.id = NEW.owner_id AND po.property_id = NEW.property_id;

    SELECT je.entry_number INTO STRICT v_journal_number
    FROM public.finance_journal_entries je
    WHERE je.id = NEW.journal_entry_id AND je.property_id = NEW.property_id;

    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (NEW.property_id,
         'OWNER_CAPITAL_POSTED',
         'OWNER_CAPITAL_CONTRIBUTION',
         NEW.id,
         jsonb_build_object(
             'contributionNumber', NEW.contribution_number,
             'ownerId', NEW.owner_id::text,
             'ownerName', v_owner_name,
             'method', NEW.contribution_method,
             'amount', NEW.amount,
             'journalEntryNumber', v_journal_number,
             'verificationMode', NEW.verification_mode,
             'idempotencyKey', NEW.idempotency_key
         ),
         NEW.created_by);
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION fn_v38_audit_capital_contribution_insert() FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v38_audit_capital_contribution_insert
AFTER INSERT ON public.owner_capital_contributions
FOR EACH ROW EXECUTE FUNCTION fn_v38_audit_capital_contribution_insert();
