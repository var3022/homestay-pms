package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.StatementLineDirection;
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
public class FinanceBankStatementLineResponse {

    private UUID id;
    private UUID propertyId;
    private UUID bankAccountId;
    private UUID importBatchId;
    private int lineSequence;
    private LocalDate transactionDate;
    private LocalDate valueDate;
    private StatementLineDirection direction;
    private BigDecimal amount;
    private String bankReference;
    private String narration;
    private BigDecimal runningStatementBalance;
    private Instant createdAt;
}
