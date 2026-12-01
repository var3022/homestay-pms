package com.homestay.pms_backend.dto.request;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class DepositApplicationRequest {

    @NotNull(message = "Advance receipt ID is required")
    private UUID advanceReceiptId;

    @NotNull(message = "Application amount is required")
    @DecimalMin(value = "0.01", message = "Application amount must be at least 0.01")
    private BigDecimal amount;
}
