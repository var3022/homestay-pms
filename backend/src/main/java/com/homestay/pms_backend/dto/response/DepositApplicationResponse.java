package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.DepositApplicationStatus;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class DepositApplicationResponse {

    private UUID id;
    private UUID propertyId;
    private UUID folioId;
    private UUID reservationId;
    private UUID guestId;
    private UUID advanceReceiptId;
    private String receiptNumber;
    private String applicationNumber;
    private BigDecimal amount;
    private String currency;
    private DepositApplicationStatus status;
    private UUID debitAccountId;
    private String debitAccountCode;
    private UUID creditAccountId;
    private String creditAccountCode;
    private UUID journalEntryId;
    private String journalEntryNumber;
    private String idempotencyKey;
    private Instant appliedAt;
    private Instant createdAt;
    private String createdBy;
}
