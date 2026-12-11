-- V48: Manually VERIFIED guest-advance refund settlement.
-- Records an already-disbursed bank/cash refund; DOES NOT send a bank transfer.
-- Full finance journal, immutability and source references are atomic.
-- Only run on disposable CI until financial/reconciliation acceptance clears release.

CREATE SEQUENCE guest_advance_refund_journal_number_seq START WITH 10001 INCREMENT BY 1;

CREATE TABLE guest_advance_refund_disbursements (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    property_id UUID NOT NULL,
    request_id UUID NOT NULL,
    folio_id UUID NOT NULL,
    original_advance_receipt_id UUID NOT NULL,
    amount NUMERIC(18,2) NOT NULL,
    currency VARCHAR(3) NOT NULL DEFAULT 'INR',
    payment_method VARCHAR(20) NOT NULL,
    external_reference VARCHAR(128),
    verification_notes VARCHAR(500) NOT NULL,
    verified_by UUID NOT NULL,
    verified_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    accounting_date DATE NOT NULL,
    journal_entry_id UUID NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'POSTED',

    CONSTRAINT uq_refund_disbursements_property_id UNIQUE(property_id,id),
    CONSTRAINT uq_refund_disbursements_request UNIQUE(property_id,request_id),
    CONSTRAINT uq_refund_disbursements_journal UNIQUE(property_id,journal_entry_id),
    CONSTRAINT fk_refund_disbursements_request FOREIGN KEY(property_id,request_id)
        REFERENCES guest_refund_requests(property_id,id) ON DELETE RESTRICT,
    CONSTRAINT fk_refund_disbursements_folio FOREIGN KEY(property_id,folio_id)
        REFERENCES guest_folios(property_id,id) ON DELETE RESTRICT,
    CONSTRAINT fk_refund_disbursements_receipt FOREIGN KEY(property_id,original_advance_receipt_id)
        REFERENCES guest_advance_receipts(property_id,id) ON DELETE RESTRICT,
    CONSTRAINT fk_refund_disbursements_journal FOREIGN KEY(property_id,journal_entry_id)
        REFERENCES finance_journal_entries(property_id,id) ON DELETE RESTRICT,
    CONSTRAINT fk_refund_disbursements_staff FOREIGN KEY(verified_by)
        REFERENCES staff_users(id) ON DELETE RESTRICT,
    CONSTRAINT chk_refund_disbursements_amount CHECK(amount > 0),
    CONSTRAINT chk_refund_disbursements_currency CHECK(currency='INR'),
    CONSTRAINT chk_refund_disbursements_method CHECK(payment_method IN ('CASH_PAYMENT','BANK_PAYMENT')),
    CONSTRAINT chk_refund_disbursements_status CHECK(status='POSTED'),
    CONSTRAINT chk_refund_disbursements_notes CHECK(LENGTH(BTRIM(verification_notes)) BETWEEN 1 AND 500),
    CONSTRAINT chk_refund_disbursements_reference CHECK(
        payment_method='CASH_PAYMENT'
        OR (external_reference IS NOT NULL AND LENGTH(BTRIM(external_reference)) BETWEEN 1 AND 128))
);

CREATE UNIQUE INDEX uq_guest_advance_refund_bank_reference
  ON guest_advance_refund_disbursements (property_id,LOWER(BTRIM(external_reference)))
  WHERE payment_method='BANK_PAYMENT';

CREATE INDEX idx_refund_disbursements_property_date
  ON guest_advance_refund_disbursements(property_id,accounting_date DESC);

CREATE FUNCTION fn_v48_validate_refund_disbursement()
RETURNS TRIGGER LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,pg_temp AS $$
DECLARE
    v_debit_count INT;
    v_credit_count INT;
    v_line_count INT;
BEGIN
    IF TG_OP <> 'INSERT' THEN
        RAISE EXCEPTION 'Posted guest refund disbursements are immutable';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM guest_refund_requests r
        JOIN guest_refund_review_decisions d
          ON d.property_id=r.property_id AND d.request_id=r.id
        WHERE r.property_id=NEW.property_id AND r.id=NEW.request_id
          AND r.folio_id=NEW.folio_id
          AND r.original_advance_receipt_id=NEW.original_advance_receipt_id
          AND r.source_type='UNAPPLIED_ADVANCE'
          AND r.amount=NEW.amount
          AND d.decision='APPROVED'
          AND d.reviewer_staff_user_id<>NEW.verified_by
    ) THEN
        RAISE EXCEPTION 'Disbursement requires a source-linked approved advance refund and separate verifier';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM finance_journal_entries je
        WHERE je.id=NEW.journal_entry_id
          AND je.property_id=NEW.property_id
          AND je.source_type='GUEST_ADVANCE_REFUND'
          AND je.source_id=NEW.id
          AND je.status='POSTED'
          AND je.total_amount=NEW.amount
          AND je.currency=NEW.currency
          AND je.accounting_date=NEW.accounting_date
    ) THEN
        RAISE EXCEPTION 'Refund disbursement requires matching posted journal entry';
    END IF;

    SELECT
      COUNT(*),
      COUNT(*) FILTER (WHERE a.account_code='2100' AND l.debit_amount=NEW.amount AND l.credit_amount=0),
      COUNT(*) FILTER (WHERE a.account_code=CASE WHEN NEW.payment_method='CASH_PAYMENT'
                                                  THEN '1010' ELSE '1020' END
                             AND l.credit_amount=NEW.amount AND l.debit_amount=0)
    INTO v_line_count,v_debit_count,v_credit_count
    FROM finance_journal_lines l
    JOIN finance_accounts a ON a.property_id=l.property_id AND a.id=l.account_id
    WHERE l.journal_entry_id=NEW.journal_entry_id AND l.property_id=NEW.property_id;

    IF v_line_count<>2 OR v_debit_count<>1 OR v_credit_count<>1 THEN
        RAISE EXCEPTION 'Refund journal must debit 2100 and credit verified cash/bank, exactly two lines';
    END IF;
    RETURN NEW;
END;
$$;

REVOKE ALL ON FUNCTION fn_v48_validate_refund_disbursement()
    FROM PUBLIC,pms_app,pms_auth,pms_finance_admin,pms_recon;

CREATE TRIGGER trg_v48_refund_disbursement_integrity
BEFORE INSERT OR UPDATE OR DELETE ON guest_advance_refund_disbursements
FOR EACH ROW EXECUTE FUNCTION fn_v48_validate_refund_disbursement();

REVOKE ALL ON guest_advance_refund_disbursements
    FROM PUBLIC,pms_app,pms_auth,pms_finance_admin,pms_recon;
GRANT SELECT ON guest_advance_refund_disbursements TO pms_app;

CREATE FUNCTION fn_v48_record_verified_advance_refund(
    p_property_id UUID,
    p_request_id UUID,
    p_method VARCHAR,
    p_external_reference VARCHAR,
    p_verification_notes VARCHAR,
    p_cash_acked BOOLEAN,
    p_bank_debit_verified BOOLEAN,
    p_actor_id UUID
) RETURNS UUID
LANGUAGE plpgsql SECURITY DEFINER SET search_path=public,pg_temp AS $$
DECLARE
    v_request RECORD;
    v_existing RECORD;
    v_property_code VARCHAR;
    v_property_tz VARCHAR;
    v_today DATE;
    v_period_id UUID;
    v_locked_until DATE;
    v_liability_id UUID;
    v_cashbank_id UUID;
    v_folio_reservation UUID;
    v_folio_guest UUID;
    v_disbursement UUID;
    v_journal UUID;
    v_reference VARCHAR(128);
    v_journal_number VARCHAR(50);
    v_reserved_original NUMERIC(18,2);
    v_received_original NUMERIC(18,2);
    v_applied_original NUMERIC(18,2);
    v_received_folio NUMERIC(18,2);
    v_applied_folio NUMERIC(18,2);
    v_reserved_folio NUMERIC(18,2);
BEGIN
    IF p_property_id IS NULL OR p_request_id IS NULL OR p_actor_id IS NULL
       OR p_method IS NULL OR p_method NOT IN ('CASH_PAYMENT','BANK_PAYMENT')
       OR p_verification_notes IS NULL
       OR LENGTH(BTRIM(p_verification_notes)) NOT BETWEEN 1 AND 500 THEN
       RAISE EXCEPTION 'Invalid verified guest advance refund settlement';
    END IF;

    v_reference:=NULLIF(BTRIM(p_external_reference),'');
    IF p_method='CASH_PAYMENT' THEN
        IF p_cash_acked IS DISTINCT FROM TRUE THEN
            RAISE EXCEPTION 'Cash refund must have physical cash disbursement acknowledgement';
        END IF;
    ELSE
        IF p_bank_debit_verified IS DISTINCT FROM TRUE OR v_reference IS NULL
           OR LENGTH(v_reference)>128 THEN
            RAISE EXCEPTION 'Bank refund must have verified debit evidence and UTR/reference';
        END IF;
    END IF;

    SELECT p.code,COALESCE(NULLIF(BTRIM(p.timezone),''),'Asia/Kolkata')
    INTO v_property_code,v_property_tz FROM properties p WHERE p.id=p_property_id;
    IF NOT FOUND THEN RAISE EXCEPTION 'Refund property not found'; END IF;
    v_today:=(CURRENT_TIMESTAMP AT TIME ZONE v_property_tz)::DATE;

    -- Read before locking to define stable finance -> accounting period -> folio order.
    SELECT books_locked_until_date INTO v_locked_until
    FROM property_financial_settings WHERE property_id=p_property_id FOR SHARE;
    IF NOT FOUND OR (v_locked_until IS NOT NULL AND v_today<=v_locked_until) THEN
        RAISE EXCEPTION 'Refund posting date is locked or financial settings are unavailable';
    END IF;

    SELECT id INTO v_period_id FROM finance_accounting_periods
    WHERE property_id=p_property_id AND status='OPEN'
      AND v_today BETWEEN start_date AND end_date FOR SHARE;
    IF NOT FOUND THEN RAISE EXCEPTION 'No open accounting period for refund date'; END IF;

    SELECT r.folio_id INTO v_folio_reservation
    FROM guest_refund_requests r
    WHERE r.id=p_request_id AND r.property_id=p_property_id AND r.source_type='UNAPPLIED_ADVANCE';
    IF NOT FOUND THEN RAISE EXCEPTION 'Advance refund request not found'; END IF;

    SELECT reservation_id,guest_id INTO v_folio_reservation,v_folio_guest
    FROM guest_folios WHERE property_id=p_property_id
      AND id=(SELECT folio_id FROM guest_refund_requests
               WHERE id=p_request_id AND property_id=p_property_id)
    FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Refund folio not found'; END IF;

    SELECT r.id,r.folio_id,r.original_advance_receipt_id,r.amount,r.requested_by,
           d.reviewer_staff_user_id
    INTO v_request FROM guest_refund_requests r
    JOIN guest_refund_review_decisions d
       ON d.property_id=r.property_id AND d.request_id=r.id
    WHERE r.property_id=p_property_id AND r.id=p_request_id
      AND r.source_type='UNAPPLIED_ADVANCE'
      AND d.decision='APPROVED'
    FOR UPDATE OF r;
    IF NOT FOUND THEN RAISE EXCEPTION 'Refund requires independent approval'; END IF;

    IF p_actor_id::TEXT=v_request.requested_by
       OR p_actor_id=v_request.reviewer_staff_user_id THEN
        RAISE EXCEPTION 'Refund payout verifier must be separate from requester and approver';
    END IF;

    IF NOT EXISTS(
      SELECT 1 FROM staff_users u WHERE u.id=p_actor_id
        AND u.is_active AND NOT u.is_locked
        AND (
            EXISTS(SELECT 1 FROM staff_global_roles g
                WHERE g.staff_user_id=u.id AND g.role_code='SUPER_ADMIN')
            OR EXISTS(SELECT 1 FROM staff_property_roles p
                WHERE p.staff_user_id=u.id AND p.property_id=p_property_id
                  AND p.role_code='PROPERTY_ADMIN')
        )
    ) THEN RAISE EXCEPTION 'Refund payout verifier must be active administrator'; END IF;

    SELECT id,payment_method,external_reference,verification_notes,verified_by,amount
    INTO v_existing
    FROM guest_advance_refund_disbursements
    WHERE property_id=p_property_id AND request_id=p_request_id;
    IF FOUND THEN
        IF v_existing.payment_method=p_method
          AND v_existing.external_reference IS NOT DISTINCT FROM v_reference
          AND v_existing.verification_notes=p_verification_notes
          AND v_existing.verified_by=p_actor_id
          AND v_existing.amount=v_request.amount THEN
            RETURN v_existing.id;
        END IF;
        RAISE EXCEPTION 'Refund already settled with different evidence';
    END IF;

    SELECT amount INTO v_received_original FROM guest_advance_receipts
    WHERE property_id=p_property_id AND id=v_request.original_advance_receipt_id
      AND folio_id=v_request.folio_id AND status='POSTED' FOR UPDATE;
    IF NOT FOUND THEN RAISE EXCEPTION 'Original guest advance is not posted'; END IF;

    SELECT COALESCE(SUM(amount),0) INTO v_applied_original
    FROM guest_deposit_applications
    WHERE property_id=p_property_id AND folio_id=v_request.folio_id
      AND advance_receipt_id=v_request.original_advance_receipt_id AND status='POSTED';

    SELECT COALESCE(SUM(r.amount),0) INTO v_reserved_original
    FROM guest_refund_requests r LEFT JOIN guest_refund_review_decisions d
      ON d.property_id=r.property_id AND d.request_id=r.id
    WHERE r.property_id=p_property_id AND r.original_advance_receipt_id=v_request.original_advance_receipt_id
      AND d.decision IS DISTINCT FROM 'REJECTED';

    SELECT COALESCE(SUM(amount),0) INTO v_received_folio FROM guest_advance_receipts
    WHERE property_id=p_property_id AND folio_id=v_request.folio_id AND status='POSTED';
    SELECT COALESCE(SUM(amount),0) INTO v_applied_folio FROM guest_deposit_applications
    WHERE property_id=p_property_id AND folio_id=v_request.folio_id AND status='POSTED';
    SELECT COALESCE(SUM(r.amount),0) INTO v_reserved_folio FROM guest_refund_requests r
    LEFT JOIN guest_refund_review_decisions d
      ON d.property_id=r.property_id AND d.request_id=r.id
    WHERE r.property_id=p_property_id AND r.folio_id=v_request.folio_id
      AND r.source_type='UNAPPLIED_ADVANCE'
      AND d.decision IS DISTINCT FROM 'REJECTED';

    IF v_reserved_original>v_received_original-v_applied_original
        OR v_reserved_folio>v_received_folio-v_applied_folio THEN
        RAISE EXCEPTION 'Advance liability does not cover all reserved and approved refunds';
    END IF;

    SELECT id INTO v_liability_id FROM finance_accounts WHERE property_id=p_property_id
      AND account_code='2100' AND is_active AND is_allow_posting;
    IF NOT FOUND THEN RAISE EXCEPTION 'Guest advance liability account unavailable'; END IF;
    SELECT id INTO v_cashbank_id FROM finance_accounts WHERE property_id=p_property_id
      AND account_code=CASE WHEN p_method='CASH_PAYMENT' THEN '1010' ELSE '1020' END
      AND is_active AND is_allow_posting;
    IF NOT FOUND THEN RAISE EXCEPTION 'Refund cash/bank account unavailable'; END IF;

    v_disbursement:=gen_random_uuid();
    v_journal:=gen_random_uuid();
    v_journal_number:='JE-RFD-'||v_property_code||'-'||NEXTVAL('guest_advance_refund_journal_number_seq')::TEXT;

    INSERT INTO finance_journal_entries
       (id,property_id,accounting_period_id,entry_number,transaction_date,accounting_date,
        entry_type,status,currency,description,reference,source_type,source_id,total_amount,created_by)
    VALUES
       (v_journal,p_property_id,v_period_id,v_journal_number,v_today,v_today,
        'STANDARD','DRAFT','INR','Verified advance refund of guest liability',
        'ADVANCE_REFUND','GUEST_ADVANCE_REFUND',v_disbursement,0.00,p_actor_id::TEXT);

    INSERT INTO finance_journal_lines
       (property_id,journal_entry_id,account_id,line_number,debit_amount,credit_amount,
        description,reservation_id,guest_id,entity_type,entity_id)
    VALUES
       (p_property_id,v_journal,v_liability_id,1,v_request.amount,0,
        'Return of unapplied guest advance',v_folio_reservation,v_folio_guest,
        'GUEST_ADVANCE_REFUND',v_disbursement),
       (p_property_id,v_journal,v_cashbank_id,2,0,v_request.amount,
        'Verified cash/bank guest refund',v_folio_reservation,v_folio_guest,
        'GUEST_ADVANCE_REFUND',v_disbursement);

    PERFORM fn_post_journal_entry(v_journal,p_actor_id::TEXT);

    INSERT INTO guest_advance_refund_disbursements
        (id,property_id,request_id,folio_id,original_advance_receipt_id,amount,
         payment_method,external_reference,verification_notes,verified_by,accounting_date,journal_entry_id)
    VALUES (v_disbursement,p_property_id,p_request_id,v_request.folio_id,
            v_request.original_advance_receipt_id,v_request.amount,
            p_method,v_reference,p_verification_notes,p_actor_id,v_today,v_journal);

    RETURN v_disbursement;
END;
$$;

REVOKE ALL ON FUNCTION fn_v48_record_verified_advance_refund(
    UUID,UUID,VARCHAR,VARCHAR,VARCHAR,BOOLEAN,BOOLEAN,UUID)
    FROM PUBLIC,pms_auth,pms_finance_admin,pms_recon;
GRANT EXECUTE ON FUNCTION fn_v48_record_verified_advance_refund(
    UUID,UUID,VARCHAR,VARCHAR,VARCHAR,BOOLEAN,BOOLEAN,UUID) TO pms_app;
GRANT USAGE,SELECT ON SEQUENCE guest_advance_refund_journal_number_seq TO pms_admin;
