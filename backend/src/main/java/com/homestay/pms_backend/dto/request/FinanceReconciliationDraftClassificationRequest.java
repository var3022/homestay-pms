package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.ReconciliationClassificationSourceDomain;
import com.homestay.pms_backend.enums.ReconciliationDraftClassificationType;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public class FinanceReconciliationDraftClassificationRequest {

    @NotNull(message = "sourceDomain is required")
    private ReconciliationClassificationSourceDomain sourceDomain;

    private UUID statementLineId;

    private UUID journalLineId;

    private UUID pairedJournalLineId;

    @NotNull(message = "classification is required")
    private ReconciliationDraftClassificationType classification;

    @NotBlank(message = "notes is required")
    @Size(max = 500, message = "notes must not exceed 500 characters")
    private String notes;

    public ReconciliationClassificationSourceDomain getSourceDomain() { return sourceDomain; }
    public void setSourceDomain(ReconciliationClassificationSourceDomain sourceDomain) { this.sourceDomain = sourceDomain; }

    public UUID getStatementLineId() { return statementLineId; }
    public void setStatementLineId(UUID statementLineId) { this.statementLineId = statementLineId; }

    public UUID getJournalLineId() { return journalLineId; }
    public void setJournalLineId(UUID journalLineId) { this.journalLineId = journalLineId; }

    public UUID getPairedJournalLineId() { return pairedJournalLineId; }
    public void setPairedJournalLineId(UUID pairedJournalLineId) { this.pairedJournalLineId = pairedJournalLineId; }

    public ReconciliationDraftClassificationType getClassification() { return classification; }
    public void setClassification(ReconciliationDraftClassificationType classification) { this.classification = classification; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
}
