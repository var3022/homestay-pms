package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.GuestArCollectionResponse;
import com.homestay.pms_backend.entity.GuestArCollection;
import org.springframework.stereotype.Component;

@Component
public class GuestArCollectionMapper {

    public GuestArCollectionResponse toResponse(
            GuestArCollection entity,
            String debitAccountCode,
            String creditAccountCode,
            String journalEntryNumber
    ) {
        GuestArCollectionResponse resp = new GuestArCollectionResponse();
        resp.setId(entity.getId());
        resp.setPropertyId(entity.getPropertyId());
        resp.setFolioId(entity.getFolioId());
        resp.setReservationId(entity.getReservationId());
        resp.setGuestId(entity.getGuestId());
        resp.setCollectionNumber(entity.getCollectionNumber());
        resp.setPaymentMethod(entity.getPaymentMethod());
        resp.setPaymentDate(entity.getPaymentDate());
        resp.setAmount(entity.getAmount());
        resp.setCurrency(entity.getCurrency());
        resp.setStatus(entity.getStatus());
        resp.setVerificationMode(entity.getVerificationMode());
        resp.setDebitAccountId(entity.getDebitAccountId());
        resp.setDebitAccountCode(debitAccountCode);
        resp.setCreditAccountId(entity.getCreditAccountId());
        resp.setCreditAccountCode(creditAccountCode);
        resp.setJournalEntryId(entity.getJournalEntryId());
        resp.setJournalEntryNumber(journalEntryNumber);
        resp.setExternalReference(entity.getExternalReference());
        resp.setVerifiedAt(entity.getVerifiedAt());
        resp.setVerifiedBy(entity.getVerifiedBy());
        resp.setVerificationNotes(entity.getVerificationNotes());
        resp.setIdempotencyKey(entity.getIdempotencyKey());
        resp.setCollectedAt(entity.getCollectedAt());
        resp.setCreatedAt(entity.getCreatedAt());
        resp.setCreatedBy(entity.getCreatedBy());
        return resp;
    }
}
