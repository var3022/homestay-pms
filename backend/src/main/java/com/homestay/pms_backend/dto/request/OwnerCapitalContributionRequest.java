package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.OwnerContributionMethod;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class OwnerCapitalContributionRequest {

    private UUID ownerId;
    private OwnerContributionMethod contributionMethod;
    private BigDecimal amount;
    private String currency;
    private LocalDate transactionDate;
    private LocalDate accountingDate;
    private String externalReference;
    private Boolean cashReceivedAcknowledged;
    private Boolean bankCreditVerified;
    private String verificationNotes;
}
