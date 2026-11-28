package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;
import com.homestay.pms_backend.entity.GuestAdvanceReceipt;
import org.springframework.stereotype.Component;

@Component
public class AdvanceReceiptMapper {

    public AdvanceReceiptResponse toResponse(
            GuestAdvanceReceipt receipt,
            String debitAccountCode,
            String creditAccountCode,
            String journalEntryNumber
    ) {
        if (receipt == null) {
            return null;
        }

        AdvanceReceiptResponse response = new AdvanceReceiptResponse();
        response.setId(receipt.getId());
        response.setPropertyId(receipt.getPropertyId());
        response.setFolioId(receipt.getFolioId());
        response.setReservationId(receipt.getReservationId());
        response.setGuestId(receipt.getGuestId());
        response.setReceiptNumber(receipt.getReceiptNumber());
        response.setPaymentMethod(receipt.getPaymentMethod());
        response.setAmount(receipt.getAmount());
        response.setCurrency(receipt.getCurrency());
        response.setStatus(receipt.getStatus());
        response.setVerificationMode(receipt.getVerificationMode());
        response.setDebitAccountId(receipt.getDebitAccountId());
        response.setDebitAccountCode(debitAccountCode);
        response.setCreditAccountId(receipt.getCreditAccountId());
        response.setCreditAccountCode(creditAccountCode);
        response.setJournalEntryId(receipt.getJournalEntryId());
        response.setJournalEntryNumber(journalEntryNumber);
        response.setExternalReference(receipt.getExternalReference());
        response.setVerifiedAt(receipt.getVerifiedAt());
        response.setVerifiedBy(receipt.getVerifiedBy());
        response.setVerificationNotes(receipt.getVerificationNotes());
        response.setIdempotencyKey(receipt.getIdempotencyKey());
        response.setReceivedAt(receipt.getReceivedAt());
        response.setCreatedAt(receipt.getCreatedAt());
        response.setCreatedBy(receipt.getCreatedBy());

        return response;
    }
}
