package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.ReconciliationSessionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public class FinanceReconciliationSessionResponse {

    private UUID id;
    private UUID propertyId;
    private UUID bankAccountId;
    private UUID glAccountId;
    private String currency;
    private LocalDate periodStart;
    private LocalDate periodEnd;
    private BigDecimal statementOpeningBalance;
    private BigDecimal statementClosingBalance;
    private ReconciliationSessionStatus status;
    private String notes;
    private String createdBy;
    private Instant createdAt;
    private String cancelledBy;
    private Instant cancelledAt;
    private String cancelReason;
    private boolean replayed;
    private List<AttachedImportSummary> attachedImports;
    private List<AttachedMatchSummary> attachedMatches;
    private List<DraftClassificationSummary> classifications;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }

    public UUID getPropertyId() { return propertyId; }
    public void setPropertyId(UUID propertyId) { this.propertyId = propertyId; }

    public UUID getBankAccountId() { return bankAccountId; }
    public void setBankAccountId(UUID bankAccountId) { this.bankAccountId = bankAccountId; }

    public UUID getGlAccountId() { return glAccountId; }
    public void setGlAccountId(UUID glAccountId) { this.glAccountId = glAccountId; }

    public String getCurrency() { return currency; }
    public void setCurrency(String currency) { this.currency = currency; }

    public LocalDate getPeriodStart() { return periodStart; }
    public void setPeriodStart(LocalDate periodStart) { this.periodStart = periodStart; }

    public LocalDate getPeriodEnd() { return periodEnd; }
    public void setPeriodEnd(LocalDate periodEnd) { this.periodEnd = periodEnd; }

    public BigDecimal getStatementOpeningBalance() { return statementOpeningBalance; }
    public void setStatementOpeningBalance(BigDecimal statementOpeningBalance) { this.statementOpeningBalance = statementOpeningBalance; }

    public BigDecimal getStatementClosingBalance() { return statementClosingBalance; }
    public void setStatementClosingBalance(BigDecimal statementClosingBalance) { this.statementClosingBalance = statementClosingBalance; }

    public ReconciliationSessionStatus getStatus() { return status; }
    public void setStatus(ReconciliationSessionStatus status) { this.status = status; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }

    public String getCreatedBy() { return createdBy; }
    public void setCreatedBy(String createdBy) { this.createdBy = createdBy; }

    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }

    public String getCancelledBy() { return cancelledBy; }
    public void setCancelledBy(String cancelledBy) { this.cancelledBy = cancelledBy; }

    public Instant getCancelledAt() { return cancelledAt; }
    public void setCancelledAt(Instant cancelledAt) { this.cancelledAt = cancelledAt; }

    public String getCancelReason() { return cancelReason; }
    public void setCancelReason(String cancelReason) { this.cancelReason = cancelReason; }

    public boolean isReplayed() { return replayed; }
    public void setReplayed(boolean replayed) { this.replayed = replayed; }

    public List<AttachedImportSummary> getAttachedImports() { return attachedImports; }
    public void setAttachedImports(List<AttachedImportSummary> attachedImports) { this.attachedImports = attachedImports; }

    public List<AttachedMatchSummary> getAttachedMatches() { return attachedMatches; }
    public void setAttachedMatches(List<AttachedMatchSummary> attachedMatches) { this.attachedMatches = attachedMatches; }

    public List<DraftClassificationSummary> getClassifications() { return classifications; }
    public void setClassifications(List<DraftClassificationSummary> classifications) { this.classifications = classifications; }

    public static class AttachedImportSummary {
        private UUID importBatchId;
        private LocalDate statementFrom;
        private LocalDate statementTo;
        private BigDecimal openingBalance;
        private BigDecimal closingBalance;
        private int lineCount;
        private String attachedBy;
        private Instant attachedAt;

        public UUID getImportBatchId() { return importBatchId; }
        public void setImportBatchId(UUID importBatchId) { this.importBatchId = importBatchId; }

        public LocalDate getStatementFrom() { return statementFrom; }
        public void setStatementFrom(LocalDate statementFrom) { this.statementFrom = statementFrom; }

        public LocalDate getStatementTo() { return statementTo; }
        public void setStatementTo(LocalDate statementTo) { this.statementTo = statementTo; }

        public BigDecimal getOpeningBalance() { return openingBalance; }
        public void setOpeningBalance(BigDecimal openingBalance) { this.openingBalance = openingBalance; }

        public BigDecimal getClosingBalance() { return closingBalance; }
        public void setClosingBalance(BigDecimal closingBalance) { this.closingBalance = closingBalance; }

        public int getLineCount() { return lineCount; }
        public void setLineCount(int lineCount) { this.lineCount = lineCount; }

        public String getAttachedBy() { return attachedBy; }
        public void setAttachedBy(String attachedBy) { this.attachedBy = attachedBy; }

        public Instant getAttachedAt() { return attachedAt; }
        public void setAttachedAt(Instant attachedAt) { this.attachedAt = attachedAt; }
    }

    public static class AttachedMatchSummary {
        private UUID matchId;
        private UUID statementLineId;
        private UUID journalLineId;
        private BigDecimal matchedAmount;
        private String matchStatus;
        private String attachedBy;
        private Instant attachedAt;

        public UUID getMatchId() { return matchId; }
        public void setMatchId(UUID matchId) { this.matchId = matchId; }

        public UUID getStatementLineId() { return statementLineId; }
        public void setStatementLineId(UUID statementLineId) { this.statementLineId = statementLineId; }

        public UUID getJournalLineId() { return journalLineId; }
        public void setJournalLineId(UUID journalLineId) { this.journalLineId = journalLineId; }

        public BigDecimal getMatchedAmount() { return matchedAmount; }
        public void setMatchedAmount(BigDecimal matchedAmount) { this.matchedAmount = matchedAmount; }

        public String getMatchStatus() { return matchStatus; }
        public void setMatchStatus(String matchStatus) { this.matchStatus = matchStatus; }

        public String getAttachedBy() { return attachedBy; }
        public void setAttachedBy(String attachedBy) { this.attachedBy = attachedBy; }

        public Instant getAttachedAt() { return attachedAt; }
        public void setAttachedAt(Instant attachedAt) { this.attachedAt = attachedAt; }
    }

    public static class DraftClassificationSummary {
        private UUID id;
        private String sourceDomain;
        private UUID statementLineId;
        private UUID journalLineId;
        private String classification;
        private String notes;
        private String classifiedBy;
        private Instant classifiedAt;

        public UUID getId() { return id; }
        public void setId(UUID id) { this.id = id; }

        public String getSourceDomain() { return sourceDomain; }
        public void setSourceDomain(String sourceDomain) { this.sourceDomain = sourceDomain; }

        public UUID getStatementLineId() { return statementLineId; }
        public void setStatementLineId(UUID statementLineId) { this.statementLineId = statementLineId; }

        public UUID getJournalLineId() { return journalLineId; }
        public void setJournalLineId(UUID journalLineId) { this.journalLineId = journalLineId; }

        public String getClassification() { return classification; }
        public void setClassification(String classification) { this.classification = classification; }

        public String getNotes() { return notes; }
        public void setNotes(String notes) { this.notes = notes; }

        public String getClassifiedBy() { return classifiedBy; }
        public void setClassifiedBy(String classifiedBy) { this.classifiedBy = classifiedBy; }

        public Instant getClassifiedAt() { return classifiedAt; }
        public void setClassifiedAt(Instant classifiedAt) { this.classifiedAt = classifiedAt; }
    }
}
