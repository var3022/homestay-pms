-- V40: immutable, DB-generated supplier payment audit, with runtime role INSERT denied.
-- Isolated validation only; production deployment and migration remain blocked.

CREATE OR REPLACE FUNCTION fn_v40_audit_supplier_payment_insert()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
DECLARE
    v_expense_number VARCHAR(64);
    v_vendor_name VARCHAR(150);
    v_journal_number VARCHAR(50);
BEGIN
    SELECT oe.expense_number INTO STRICT v_expense_number
    FROM public.operating_expenses oe
    WHERE oe.id = NEW.operating_expense_id AND oe.property_id = NEW.property_id
      AND oe.vendor_id = NEW.vendor_id;

    SELECT fv.vendor_name INTO STRICT v_vendor_name
    FROM public.finance_vendors fv
    WHERE fv.id = NEW.vendor_id AND fv.property_id = NEW.property_id;

    SELECT je.entry_number INTO STRICT v_journal_number
    FROM public.finance_journal_entries je
    WHERE je.id = NEW.journal_entry_id AND je.property_id = NEW.property_id;

    INSERT INTO public.finance_audit_events
        (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
    VALUES
        (NEW.property_id,
         'SUPPLIER_BILL_PAYMENT_POSTED',
         'SUPPLIER_BILL_PAYMENT',
         NEW.id,
         jsonb_build_object(
             'paymentNumber', NEW.payment_number,
             'expenseNumber', v_expense_number,
             'vendorId', NEW.vendor_id::text,
             'vendorName', v_vendor_name,
             'method', NEW.payment_method,
             'amount', NEW.amount,
             'journalEntryNumber', v_journal_number,
             'idempotencyKey', NEW.idempotency_key
         ),
         NEW.created_by);
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION fn_v40_audit_supplier_payment_insert()
FROM PUBLIC, pms_app, pms_auth, pms_finance_admin, pms_recon;

CREATE TRIGGER trg_v40_audit_supplier_payment_insert
AFTER INSERT ON public.supplier_bill_payments
FOR EACH ROW EXECUTE FUNCTION fn_v40_audit_supplier_payment_insert();
