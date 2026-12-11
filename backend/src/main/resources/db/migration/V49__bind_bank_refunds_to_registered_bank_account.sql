-- V49: A manually verified bank refund must name the EXACT registered
-- property bank account whose mapped GL account receives the credit.
-- V48 posted bank refunds against GL code 1020; until multi-bank journal
-- selection is implemented, refuse banks mapped to any other GL.
-- Disable direct V48 app execution; only V49 wrapper may invoke it.

CREATE TABLE guest_advance_refund_bank_evidence (
    property_id UUID NOT NULL,
    disbursement_id UUID NOT NULL,
    bank_account_id UUID NOT NULL,
    gl_account_id UUID NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT pk_guest_refund_bank_evidence PRIMARY KEY(property_id,disbursement_id),
    CONSTRAINT fk_guest_refund_bank_disbursement
      FOREIGN KEY(property_id,disbursement_id)
      REFERENCES guest_advance_refund_disbursements(property_id,id) ON DELETE RESTRICT,
    CONSTRAINT fk_guest_refund_registered_bank
      FOREIGN KEY(property_id,bank_account_id,gl_account_id)
      REFERENCES finance_bank_accounts(property_id,id,gl_account_id) ON DELETE RESTRICT
);

CREATE FUNCTION fn_v49_validate_guest_refund_bank_evidence()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER
SET search_path=public,pg_temp AS $$
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Guest refund bank account evidence is immutable';
    END IF;
    IF NOT EXISTS (
        SELECT 1 FROM guest_advance_refund_disbursements p
        JOIN finance_journal_entries je
          ON je.property_id=p.property_id AND je.id=p.journal_entry_id
        JOIN finance_journal_lines jl
          ON jl.property_id=p.property_id AND jl.journal_entry_id=je.id
        WHERE p.property_id=NEW.property_id AND p.id=NEW.disbursement_id
          AND p.payment_method='BANK_PAYMENT'
          AND je.status='POSTED'
          AND jl.account_id=NEW.gl_account_id
          AND jl.credit_amount=p.amount AND jl.debit_amount=0
    ) THEN
        RAISE EXCEPTION 'Refund bank evidence does not identify its actual credited GL account';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION fn_v49_validate_guest_refund_bank_evidence()
  FROM PUBLIC,pms_app,pms_auth,pms_finance_admin,pms_recon;

CREATE TRIGGER trg_v49_guest_refund_bank_evidence_immutable
BEFORE INSERT OR UPDATE OR DELETE ON guest_advance_refund_bank_evidence
FOR EACH ROW EXECUTE FUNCTION fn_v49_validate_guest_refund_bank_evidence();

REVOKE ALL ON guest_advance_refund_bank_evidence
  FROM PUBLIC,pms_app,pms_auth,pms_finance_admin,pms_recon;
GRANT SELECT ON guest_advance_refund_bank_evidence TO pms_app;

REVOKE EXECUTE ON FUNCTION fn_v48_record_verified_advance_refund(
    UUID,UUID,VARCHAR,VARCHAR,VARCHAR,BOOLEAN,BOOLEAN,UUID)
    FROM pms_app;

CREATE FUNCTION fn_v49_record_verified_advance_refund(
    p_property_id UUID,
    p_request_id UUID,
    p_bank_account_id UUID,
    p_method VARCHAR,
    p_external_reference VARCHAR,
    p_verification_notes VARCHAR,
    p_cash_acked BOOLEAN,
    p_bank_debit_verified BOOLEAN,
    p_actor_id UUID
) RETURNS UUID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,pg_temp AS $$
DECLARE
    v_gl_account_id UUID;
    v_disbursement_id UUID;
    v_registered_bank_id UUID;
BEGIN
    IF p_method='BANK_PAYMENT' THEN
        IF p_bank_account_id IS NULL THEN
            RAISE EXCEPTION 'Bank refund requires the actual registered property bank account';
        END IF;

        SELECT ba.gl_account_id INTO v_gl_account_id
        FROM finance_bank_accounts ba
        JOIN finance_accounts fa ON fa.id=ba.gl_account_id
          AND fa.property_id=ba.property_id
        WHERE ba.property_id=p_property_id AND ba.id=p_bank_account_id
          AND ba.is_active AND ba.currency='INR'
          AND fa.is_active AND fa.is_allow_posting
          AND fa.account_code='1020'
        FOR SHARE OF ba;

        IF NOT FOUND THEN
            RAISE EXCEPTION 'Bank refund must use an active registered bank account mapped to GL 1020';
        END IF;

        v_disbursement_id:=fn_v48_record_verified_advance_refund(
            p_property_id,p_request_id,p_method,p_external_reference,
            p_verification_notes,p_cash_acked,p_bank_debit_verified,p_actor_id);

        INSERT INTO guest_advance_refund_bank_evidence
            (property_id,disbursement_id,bank_account_id,gl_account_id)
        VALUES (p_property_id,v_disbursement_id,p_bank_account_id,v_gl_account_id)
        ON CONFLICT(property_id,disbursement_id) DO NOTHING;

        SELECT bank_account_id INTO v_registered_bank_id
        FROM guest_advance_refund_bank_evidence
        WHERE property_id=p_property_id AND disbursement_id=v_disbursement_id;
        IF v_registered_bank_id IS DISTINCT FROM p_bank_account_id THEN
            RAISE EXCEPTION 'A previously recorded refund cannot be assigned to a different bank';
        END IF;

        RETURN v_disbursement_id;
    ELSIF p_method='CASH_PAYMENT' THEN
        IF p_bank_account_id IS NOT NULL THEN
            RAISE EXCEPTION 'Cash refunds must not reference a bank account';
        END IF;
        RETURN fn_v48_record_verified_advance_refund(
            p_property_id,p_request_id,p_method,p_external_reference,
            p_verification_notes,p_cash_acked,p_bank_debit_verified,p_actor_id);
    END IF;
    RAISE EXCEPTION 'Unknown refund method';
END;
$$;

REVOKE ALL ON FUNCTION fn_v49_record_verified_advance_refund(
    UUID,UUID,UUID,VARCHAR,VARCHAR,VARCHAR,BOOLEAN,BOOLEAN,UUID)
    FROM PUBLIC,pms_auth,pms_finance_admin,pms_recon;
GRANT EXECUTE ON FUNCTION fn_v49_record_verified_advance_refund(
    UUID,UUID,UUID,VARCHAR,VARCHAR,VARCHAR,BOOLEAN,BOOLEAN,UUID)
    TO pms_app;
