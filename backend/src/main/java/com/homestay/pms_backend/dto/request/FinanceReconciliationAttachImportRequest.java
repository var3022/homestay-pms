package com.homestay.pms_backend.dto.request;

import jakarta.validation.constraints.NotNull;

import java.util.UUID;

public class FinanceReconciliationAttachImportRequest {

    @NotNull(message = "importBatchId is required")
    private UUID importBatchId;

    public UUID getImportBatchId() { return importBatchId; }
    public void setImportBatchId(UUID importBatchId) { this.importBatchId = importBatchId; }
}
