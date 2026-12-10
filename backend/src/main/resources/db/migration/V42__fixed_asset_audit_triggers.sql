-- V42: database-derived fixed asset policy, acquisition and operational change audits.
-- Restricted pms_app cannot directly INSERT finance_audit_events.
-- Only isolated validation; deployment is not authorized.

CREATE OR REPLACE FUNCTION fn_v42_audit_asset_policy_insert()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (NEW.property_id,
         'FIXED_ASSET_POLICY_APPROVED',
         'PROPERTY_ASSET_POLICY',
         NEW.id,
         jsonb_build_object(
             'policyVersion', NEW.policy_version,
             'capitalizationStatus', NEW.capitalization_status,
             'taxBasisStatus', NEW.tax_basis_status,
             'effectiveDate', NEW.effective_date::text,
             'supportingPolicyReference', NEW.supporting_policy_reference
         ),
         NEW.approved_by);
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION fn_v42_audit_asset_policy_insert()
FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v42_audit_asset_policy_insert
AFTER INSERT ON public.property_asset_policies
FOR EACH ROW EXECUTE FUNCTION fn_v42_audit_asset_policy_insert();

CREATE OR REPLACE FUNCTION fn_v42_audit_asset_insert()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_journal_number VARCHAR(50);
BEGIN
    SELECT je.entry_number INTO STRICT v_journal_number
    FROM public.finance_journal_entries je
    WHERE je.id = NEW.journal_entry_id AND je.property_id = NEW.property_id;

    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (NEW.property_id,
         'FIXED_ASSET_REGISTERED',
         'FIXED_ASSET',
         NEW.id,
         jsonb_build_object(
             'assetCode', NEW.asset_code,
             'category', NEW.asset_category,
             'acquisitionMethod', NEW.acquisition_method,
             'acquisitionCost', NEW.acquisition_cost,
             'policyVersion', NEW.policy_version,
             'journalEntryNumber', v_journal_number
         ),
         NEW.created_by);
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION fn_v42_audit_asset_insert()
FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v42_audit_asset_insert
AFTER INSERT ON public.fixed_assets
FOR EACH ROW EXECUTE FUNCTION fn_v42_audit_asset_insert();

CREATE OR REPLACE FUNCTION fn_v42_audit_asset_operational_update()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_actor TEXT;
BEGIN
    -- Current staff identity is set transaction-locally by the authenticated service;
    -- fail closed if a direct SQL update omits the audit actor.
    v_actor := NULLIF(BTRIM(current_setting('pms.audit_actor', true)), '');
    IF v_actor IS NULL OR LENGTH(v_actor) > 100 THEN
        RAISE EXCEPTION 'Financial audit integrity: fixed asset update requires a valid transaction-scoped actor.';
    END IF;

    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (NEW.property_id,
         'FIXED_ASSET_OPERATIONAL_UPDATED',
         'FIXED_ASSET',
         NEW.id,
         jsonb_build_object(
             'assetCode', NEW.asset_code,
             'old', jsonb_build_object(
                 'assetName', OLD.asset_name,
                 'description', OLD.description,
                 'roomId', OLD.room_id::text,
                 'locationLabel', OLD.location_label,
                 'operationalStatus', OLD.operational_status
             ),
             'new', jsonb_build_object(
                 'assetName', NEW.asset_name,
                 'description', NEW.description,
                 'roomId', NEW.room_id::text,
                 'locationLabel', NEW.location_label,
                 'operationalStatus', NEW.operational_status
             )
         ),
         v_actor);
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION fn_v42_audit_asset_operational_update()
FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v42_audit_asset_operational_update
AFTER UPDATE OF asset_name, description, room_id, location_label, operational_status
ON public.fixed_assets
FOR EACH ROW
WHEN (
    OLD.asset_name IS DISTINCT FROM NEW.asset_name
 OR OLD.description IS DISTINCT FROM NEW.description
 OR OLD.room_id IS DISTINCT FROM NEW.room_id
 OR OLD.location_label IS DISTINCT FROM NEW.location_label
 OR OLD.operational_status IS DISTINCT FROM NEW.operational_status
)
EXECUTE FUNCTION fn_v42_audit_asset_operational_update();
