package com.homestay.pms_backend.dto.response;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.homestay.pms_backend.enums.StatementImportSource;
import com.homestay.pms_backend.enums.StatementImportStatus;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FinanceBankStatementImportResponse {

    private UUID id;
    private UUID propertyId;
    private UUID bankAccountId;
    private StatementImportSource importSource;
    private LocalDate statementFrom;
    private LocalDate statementTo;
    private String currency;
    private BigDecimal openingBalance;
    private BigDecimal closingBalance;
    private String sourceFileName;
    private String sourceFileSha256;
    private int lineCount;
    private StatementImportStatus status;
    private String importedBy;
    private Instant createdAt;
    private Instant sealedAt;
    private List<StatementDuplicateWarningItem> duplicateWarnings = List.of();

    @JsonIgnore
    private boolean replayed = false;
}
