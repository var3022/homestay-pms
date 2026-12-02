package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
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
public class GuestArCollectionResponse {

    private UUID id;
    private UUID propertyId;
    private UUID folioId;
    private UUID reservationId;
    private UUID guestId;
    private String collectionNumber;
    private PaymentMethod paymentMethod;
    private LocalDate paymentDate;
    private BigDecimal amount;
    private String currency;
    private String status;
    private PaymentVerificationMode verificationMode;
    private UUID debitAccountId;
    private String debitAccountCode;
    private UUID creditAccountId;
    private String creditAccountCode;
    private UUID journalEntryId;
    private String journalEntryNumber;
    private String externalReference;
    private Instant verifiedAt;
    private String verifiedBy;
    private String verificationNotes;
    private String idempotencyKey;
    private Instant collectedAt;
    private Instant createdAt;
    private String createdBy;
}
