package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.OwnerContributionMethod;
import com.homestay.pms_backend.enums.OwnerContributionStatus;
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
public class OwnerCapitalContributionResponse {

    private UUID id;
    private UUID propertyId;
    private UUID ownerId;
    private String ownerName;
    private String contributionNumber;
    private OwnerContributionMethod contributionMethod;
    private BigDecimal amount;
    private String currency;
    private LocalDate transactionDate;
    private LocalDate accountingDate;
    private OwnerContributionStatus status;
    private PaymentVerificationMode verificationMode;
    private String externalReference;
    private Instant verifiedAt;
    private String verifiedBy;
    private String verificationNotes;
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
