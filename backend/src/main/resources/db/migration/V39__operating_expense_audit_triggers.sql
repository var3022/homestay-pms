-- V39: trusted database-trigger audit for vendor registration and operating expenses.
-- This migration is confined to the V38 isolated validation branch pending review.
-- Runtime pms_app remains denied direct INSERT into finance_audit_events.

CREATE OR REPLACE FUNCTION fn_v39_audit_vendor_insert()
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
         'FINANCE_VENDOR_REGISTERED',
         'FINANCE_VENDOR',
         NEW.id,
         jsonb_build_object('vendorId', NEW.id::text,
                            'vendorName', NEW.vendor_name,
                            'active', NEW.is_active),
         NEW.created_by);
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION fn_v39_audit_vendor_insert() FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v39_audit_vendor_insert
AFTER INSERT ON public.finance_vendors
FOR EACH ROW EXECUTE FUNCTION fn_v39_audit_vendor_insert();

CREATE OR REPLACE FUNCTION fn_v39_audit_operating_expense_insert()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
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
         'OPERATING_EXPENSE_POSTED',
         'OPERATING_EXPENSE',
         NEW.id,
         jsonb_build_object(
             'expenseNumber', NEW.expense_number,
             'category', NEW.expense_category,
             'paymentType', NEW.payment_type,
             'settlementStatus', NEW.settlement_status,
             'classificationDecision', NEW.classification_decision,
             'classifiedBy', NEW.classified_by,
             'amount', NEW.amount,
             'journalEntryNumber', v_journal_number,
             'idempotencyKey', NEW.idempotency_key
         ),
         NEW.created_by);
    RETURN NEW;
END;
$$;
REVOKE ALL ON FUNCTION fn_v39_audit_operating_expense_insert() FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v39_audit_operating_expense_insert
AFTER INSERT ON public.operating_expenses
FOR EACH ROW EXECUTE FUNCTION fn_v39_audit_operating_expense_insert();
