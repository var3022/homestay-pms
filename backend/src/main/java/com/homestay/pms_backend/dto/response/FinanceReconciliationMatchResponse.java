package com.homestay.pms_backend.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.homestay.pms_backend.enums.ReconciliationMatchStatus;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FinanceReconciliationMatchResponse {

    private UUID id;
    private UUID propertyId;
    private UUID bankAccountId;
    private UUID glAccountId;
    private UUID statementLineId;
    private UUID journalLineId;
    private BigDecimal matchedAmount;
    private String currency;
    private ReconciliationMatchStatus status;
    private String matchNotes;
    private String confirmedBy;
    private Instant confirmedAt;
    private String unmatchedBy;
    private Instant unmatchedAt;
    private String unmatchReason;

    @JsonIgnore
    private boolean replayed = false;
}
