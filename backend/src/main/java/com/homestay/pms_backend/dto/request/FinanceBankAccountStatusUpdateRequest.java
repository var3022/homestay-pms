package com.homestay.pms_backend.dto.request;

import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class FinanceBankAccountStatusUpdateRequest {

    @NotNull(message = "active is required")
    private Boolean active;
}
