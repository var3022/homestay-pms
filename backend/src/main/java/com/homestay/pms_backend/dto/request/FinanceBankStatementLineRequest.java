package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.StatementLineDirection;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
public class FinanceBankStatementLineRequest {

    @NotNull(message = "lineSequence is required")
    @Min(value = 1, message = "lineSequence must be >= 1")
    @Max(value = 1000, message = "lineSequence must be <= 1000")
    private Integer lineSequence;

    @NotNull(message = "transactionDate is required")
    private LocalDate transactionDate;

    private LocalDate valueDate;

    @NotNull(message = "direction is required")
    private StatementLineDirection direction;

    @NotNull(message = "amount is required")
    @DecimalMin(value = "0.01", message = "amount must be greater than 0.00")
    @Digits(integer = 16, fraction = 2, message = "amount must have at most 2 decimal places")
    private BigDecimal amount;

    @Size(max = 120, message = "bankReference must not exceed 120 characters")
    private String bankReference;

    @NotBlank(message = "narration is required")
    @Size(max = 500, message = "narration must not exceed 500 characters")
    private String narration;

    @Digits(integer = 16, fraction = 2, message = "runningStatementBalance must have at most 2 decimal places")
    private BigDecimal runningStatementBalance;
}
