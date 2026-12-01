package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.SupplierBillPaymentResponse;
import com.homestay.pms_backend.entity.SupplierBillPayment;
import org.springframework.stereotype.Component;

@Component
public class SupplierBillPaymentMapper {

    public SupplierBillPaymentResponse toResponse(
            SupplierBillPayment payment,
            String expenseNumber,
            String vendorName,
            String debitAccountCode,
            String creditAccountCode,
            String journalEntryNumber
    ) {
        SupplierBillPaymentResponse resp = new SupplierBillPaymentResponse();
        resp.setId(payment.getId());
        resp.setPropertyId(payment.getPropertyId());
        resp.setOperatingExpenseId(payment.getOperatingExpenseId());
        resp.setExpenseNumber(expenseNumber);
        resp.setVendorId(payment.getVendorId());
        resp.setVendorName(vendorName);
        resp.setPaymentNumber(payment.getPaymentNumber());
        resp.setPaymentMethod(payment.getPaymentMethod());
        resp.setAmount(payment.getAmount());
        resp.setCurrency(payment.getCurrency());
        resp.setPaymentDate(payment.getPaymentDate());
        resp.setAccountingDate(payment.getAccountingDate());
        resp.setStatus(payment.getStatus());
        resp.setVerificationMode(payment.getVerificationMode());
        resp.setExternalReference(payment.getExternalReference());
        resp.setVerifiedAt(payment.getVerifiedAt());
        resp.setVerifiedBy(payment.getVerifiedBy());
        resp.setVerificationNotes(payment.getVerificationNotes());
        resp.setDebitAccountId(payment.getDebitAccountId());
        resp.setDebitAccountCode(debitAccountCode);
        resp.setCreditAccountId(payment.getCreditAccountId());
        resp.setCreditAccountCode(creditAccountCode);
        resp.setJournalEntryId(payment.getJournalEntryId());
        resp.setJournalEntryNumber(journalEntryNumber);
        resp.setIdempotencyKey(payment.getIdempotencyKey());
        resp.setPostedAt(payment.getPostedAt());
        resp.setCreatedAt(payment.getCreatedAt());
        resp.setCreatedBy(payment.getCreatedBy());
        return resp;
    }
}
