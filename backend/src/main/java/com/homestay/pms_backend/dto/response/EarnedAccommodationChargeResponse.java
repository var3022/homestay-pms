package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.EarnedChargeStatus;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class EarnedAccommodationChargeResponse {

    private UUID id;
    private UUID propertyId;
    private UUID folioId;
    private UUID reservationId;
    private UUID guestId;
    private UUID reservationRoomId;
    private UUID roomAssignmentId;
    private UUID roomId;
    private String roomNumber;
    private LocalDate serviceDate;
    private String chargeNumber;
    private BigDecimal amount;
    private String currency;
    private EarnedChargeStatus status;
    private UUID debitAccountId;
    private String debitAccountCode;
    private UUID creditAccountId;
    private String creditAccountCode;
    private UUID journalEntryId;
    private String journalEntryNumber;
    private String idempotencyKey;
    private Instant postedAt;
    private Instant createdAt;
    private String createdBy;
}
