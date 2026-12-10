-- V41: database-owned audit for depreciation policy approval and posted depreciation.
-- Only validation branch; production migrations are not authorized.

CREATE OR REPLACE FUNCTION fn_v41_audit_depreciation_policy_insert()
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
         'DEPRECIATION_POLICY_APPROVED',
         'PROPERTY_DEPRECIATION_POLICY',
         NEW.id,
         jsonb_build_object(
             'policyVersion', NEW.policy_version,
             'status', NEW.status,
             'partialMonthConvention', NEW.partial_month_convention,
             'idleAssetTreatment', NEW.idle_asset_treatment,
             'effectiveDate', NEW.effective_date::text,
             'supportingPolicyReference', NEW.supporting_policy_reference
         ),
         NEW.approved_by);
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION fn_v41_audit_depreciation_policy_insert()
FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v41_audit_depreciation_policy_insert
AFTER INSERT ON public.property_depreciation_policies
FOR EACH ROW EXECUTE FUNCTION fn_v41_audit_depreciation_policy_insert();

CREATE OR REPLACE FUNCTION fn_v41_audit_depreciation_entry_insert()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_asset_code VARCHAR(64);
    v_journal_number VARCHAR(50);
BEGIN
    SELECT fa.asset_code INTO STRICT v_asset_code
    FROM public.fixed_assets fa
    WHERE fa.id = NEW.fixed_asset_id AND fa.property_id = NEW.property_id;

    SELECT je.entry_number INTO STRICT v_journal_number
    FROM public.finance_journal_entries je
    WHERE je.id = NEW.journal_entry_id AND je.property_id = NEW.property_id;

    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (NEW.property_id,
         'FIXED_ASSET_DEPRECIATION_POSTED',
         'FIXED_ASSET_DEPRECIATION',
         NEW.id,
         jsonb_build_object(
             'assetCode', v_asset_code,
             'depreciationMonth', NEW.depreciation_month::text,
             'depreciationAmount', NEW.depreciation_amount,
             'cumulativeDepreciation', NEW.cumulative_depreciation,
             'remainingNetBookValue', NEW.remaining_net_book_value,
             'journalEntryNumber', v_journal_number
         ),
         NEW.created_by);
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION fn_v41_audit_depreciation_entry_insert()
FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v41_audit_depreciation_entry_insert
AFTER INSERT ON public.fixed_asset_depreciation_entries
FOR EACH ROW EXECUTE FUNCTION fn_v41_audit_depreciation_entry_insert();
