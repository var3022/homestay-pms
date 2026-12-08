package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.BankAccountType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FinanceBankAccountCreateRequest {

    @NotNull(message = "glAccountId is required")
    private UUID glAccountId;

    @NotBlank(message = "accountLabel is required")
    @Size(max = 120, message = "accountLabel must not exceed 120 characters")
    private String accountLabel;

    @NotBlank(message = "bankName is required")
    @Size(max = 120, message = "bankName must not exceed 120 characters")
    private String bankName;

    @Size(max = 150, message = "accountHolderName must not exceed 150 characters")
    private String accountHolderName;

    @Size(max = 32, message = "maskedAccountNumber must not exceed 32 characters")
    private String maskedAccountNumber;

    @Size(max = 32, message = "ifscOrBranchCode must not exceed 32 characters")
    private String ifscOrBranchCode;

    @NotNull(message = "accountType is required")
    private BankAccountType accountType;

    @Pattern(regexp = "^[A-Z]{3}$", message = "currency must be a 3-letter uppercase ISO code")
    private String currency;
}
