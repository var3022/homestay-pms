package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.DepositApplicationResponse;
import com.homestay.pms_backend.entity.GuestDepositApplication;
import org.springframework.stereotype.Component;

@Component
public class DepositApplicationMapper {

    public DepositApplicationResponse toResponse(
            GuestDepositApplication app,
            String receiptNumber,
            String debitAccountCode,
            String creditAccountCode,
            String journalEntryNumber
    ) {
        if (app == null) {
            return null;
        }

        DepositApplicationResponse resp = new DepositApplicationResponse();
        resp.setId(app.getId());
        resp.setPropertyId(app.getPropertyId());
        resp.setFolioId(app.getFolioId());
        resp.setReservationId(app.getReservationId());
        resp.setGuestId(app.getGuestId());
        resp.setAdvanceReceiptId(app.getAdvanceReceiptId());
        resp.setReceiptNumber(receiptNumber);
        resp.setApplicationNumber(app.getApplicationNumber());
        resp.setAmount(app.getAmount());
        resp.setCurrency(app.getCurrency());
        resp.setStatus(app.getStatus());
        resp.setDebitAccountId(app.getDebitAccountId());
        resp.setDebitAccountCode(debitAccountCode);
        resp.setCreditAccountId(app.getCreditAccountId());
        resp.setCreditAccountCode(creditAccountCode);
        resp.setJournalEntryId(app.getJournalEntryId());
        resp.setJournalEntryNumber(journalEntryNumber);
        resp.setIdempotencyKey(app.getIdempotencyKey());
        resp.setAppliedAt(app.getAppliedAt());
        resp.setCreatedAt(app.getCreatedAt());
        resp.setCreatedBy(app.getCreatedBy());
        return resp;
    }
}
