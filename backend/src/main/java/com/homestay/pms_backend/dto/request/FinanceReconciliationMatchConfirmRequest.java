package com.homestay.pms_backend.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FinanceReconciliationMatchConfirmRequest {

    @NotNull(message = "statementLineId is required")
    private UUID statementLineId;

    @NotNull(message = "journalLineId is required")
    private UUID journalLineId;

    @Size(max = 255, message = "matchNotes must not exceed 255 characters")
    private String matchNotes;
}
