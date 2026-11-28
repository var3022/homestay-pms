package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.AdvanceReceiptStatus;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class AdvanceReceiptResponse {

    private UUID id;
    private UUID propertyId;
    private UUID folioId;
    private UUID reservationId;
    private UUID guestId;
    private String receiptNumber;
    private PaymentMethod paymentMethod;
    private BigDecimal amount;
    private String currency;
    private AdvanceReceiptStatus status;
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
    private Instant receivedAt;
    private Instant createdAt;
    private String createdBy;
}
