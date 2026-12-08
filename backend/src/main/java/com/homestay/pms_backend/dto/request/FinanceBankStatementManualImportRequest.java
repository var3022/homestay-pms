package com.homestay.pms_backend.dto.request;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@Getter
@Setter
@NoArgsConstructor
public class FinanceBankStatementManualImportRequest {

    @NotNull(message = "statementFrom is required")
    private LocalDate statementFrom;

    @NotNull(message = "statementTo is required")
    private LocalDate statementTo;

    @NotBlank(message = "currency is required")
    @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code")
    private String currency;

    @NotNull(message = "openingBalance is required")
    @Digits(integer = 16, fraction = 2, message = "openingBalance must have at most 2 decimal places")
    private BigDecimal openingBalance;

    @NotNull(message = "closingBalance is required")
    @Digits(integer = 16, fraction = 2, message = "closingBalance must have at most 2 decimal places")
    private BigDecimal closingBalance;

    @Size(max = 255, message = "sourceFileName must not exceed 255 characters")
    private String sourceFileName;

    @Pattern(regexp = "^[0-9a-fA-F]{64}$", message = "sourceFileSha256 must be a 64-character hex SHA-256 digest")
    private String sourceFileSha256;

    /**
     * Explicit acknowledgment flag for potential duplicate transactions.
     * Intentionally excluded from the canonical financial payload fingerprint.
     */
    private boolean confirmDuplicateWarnings = false;

    @NotEmpty(message = "At least one statement line is required")
    @Size(max = 1000, message = "Manual statement import cannot exceed 1,000 lines")
    @Valid
    private List<FinanceBankStatementLineRequest> lines;
}
