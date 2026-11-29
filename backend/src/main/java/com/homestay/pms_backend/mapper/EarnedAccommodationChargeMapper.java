package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.EarnedAccommodationChargeResponse;
import com.homestay.pms_backend.entity.GuestEarnedAccommodationCharge;
import org.springframework.stereotype.Component;

@Component
public class EarnedAccommodationChargeMapper {

    public EarnedAccommodationChargeResponse toResponse(
            GuestEarnedAccommodationCharge charge,
            String roomNumber,
            String debitAccountCode,
            String creditAccountCode,
            String journalEntryNumber
    ) {
        if (charge == null) {
            return null;
        }

        EarnedAccommodationChargeResponse response = new EarnedAccommodationChargeResponse();
        response.setId(charge.getId());
        response.setPropertyId(charge.getPropertyId());
        response.setFolioId(charge.getFolioId());
        response.setReservationId(charge.getReservationId());
        response.setGuestId(charge.getGuestId());
        response.setReservationRoomId(charge.getReservationRoomId());
        response.setRoomAssignmentId(charge.getRoomAssignmentId());
        response.setRoomId(charge.getRoomId());
        response.setRoomNumber(roomNumber);
        response.setServiceDate(charge.getServiceDate());
        response.setChargeNumber(charge.getChargeNumber());
        response.setAmount(charge.getAmount());
        response.setCurrency(charge.getCurrency());
        response.setStatus(charge.getStatus());
        response.setDebitAccountId(charge.getDebitAccountId());
        response.setDebitAccountCode(debitAccountCode);
        response.setCreditAccountId(charge.getCreditAccountId());
        response.setCreditAccountCode(creditAccountCode);
        response.setJournalEntryId(charge.getJournalEntryId());
        response.setJournalEntryNumber(journalEntryNumber);
        response.setIdempotencyKey(charge.getIdempotencyKey());
        response.setPostedAt(charge.getPostedAt());
        response.setCreatedAt(charge.getCreatedAt());
        response.setCreatedBy(charge.getCreatedBy());

        return response;
    }
}
