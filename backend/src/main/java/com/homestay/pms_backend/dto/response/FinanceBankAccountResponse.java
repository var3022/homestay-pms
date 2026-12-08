package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.BankAccountType;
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
public class FinanceBankAccountResponse {

    private UUID id;
    private UUID propertyId;
    private UUID glAccountId;
    private String glAccountCode;
    private String glAccountName;
    private String standardMappingCode;
    private String accountLabel;
    private String bankName;
    private String accountHolderName;
    private String maskedAccountNumber;
    private String ifscOrBranchCode;
    private BankAccountType accountType;
    private String currency;
    private BigDecimal openingReconciliationBalance;
    private LocalDate openingReconciliationDate;
    private boolean active;
    private Instant deactivatedAt;
    private String createdBy;
    private Instant createdAt;
    private Instant updatedAt;
}
