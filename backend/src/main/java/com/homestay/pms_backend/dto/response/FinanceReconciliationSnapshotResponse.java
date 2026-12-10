package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse.AttachedImportSummary;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse.AttachedMatchSummary;
import com.homestay.pms_backend.enums.ReconciliationSessionStatus;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public class FinanceReconciliationSnapshotResponse {

    private UUID sessionId;
    private UUID propertyId;
    private UUID bankAccountId;
    private UUID glAccountId;
    private String currency;
    private LocalDate periodStart;
    private LocalDate periodEnd;
    private ReconciliationSessionStatus status;

    private BigDecimal statementOpeningBalance;
    private BigDecimal statementClosingBalance;
    private BigDecimal actualGlBookBalance;
    private BigDecimal verifiedDepositsInTransitTotal;
    private BigDecimal verifiedUnpresentedPaymentsTotal;
    private BigDecimal adjustedBankBalance;
    private BigDecimal reconciledDifference;

    private String finalizedBy;
    private Instant finalizedAt;
    private String finalizationIdempotencyKey;
    private boolean replayed;

    private List<AttachedImportSummary> attachedImports;
    private List<AttachedMatchSummary> finalizedMatches;
    private List<OutstandingItemSnapshot> outstandingItems;
    private List<ItemResolutionSnapshot> itemResolutions;
    private List<DuplicateDispositionSnapshot> duplicateDispositions;

    public UUID getSessionId() { return sessionId; }
    public void setSessionId(UUID sessionId) { this.sessionId = sessionId; }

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

    public ReconciliationSessionStatus getStatus() { return status; }
    public void setStatus(ReconciliationSessionStatus status) { this.status = status; }

    public BigDecimal getStatementOpeningBalance() { return statementOpeningBalance; }
    public void setStatementOpeningBalance(BigDecimal statementOpeningBalance) { this.statementOpeningBalance = statementOpeningBalance; }

    public BigDecimal getStatementClosingBalance() { return statementClosingBalance; }
    public void setStatementClosingBalance(BigDecimal statementClosingBalance) { this.statementClosingBalance = statementClosingBalance; }

    public BigDecimal getActualGlBookBalance() { return actualGlBookBalance; }
    public void setActualGlBookBalance(BigDecimal actualGlBookBalance) { this.actualGlBookBalance = actualGlBookBalance; }

    public BigDecimal getVerifiedDepositsInTransitTotal() { return verifiedDepositsInTransitTotal; }
    public void setVerifiedDepositsInTransitTotal(BigDecimal verifiedDepositsInTransitTotal) { this.verifiedDepositsInTransitTotal = verifiedDepositsInTransitTotal; }

    public BigDecimal getVerifiedUnpresentedPaymentsTotal() { return verifiedUnpresentedPaymentsTotal; }
    public void setVerifiedUnpresentedPaymentsTotal(BigDecimal verifiedUnpresentedPaymentsTotal) { this.verifiedUnpresentedPaymentsTotal = verifiedUnpresentedPaymentsTotal; }

    public BigDecimal getAdjustedBankBalance() { return adjustedBankBalance; }
    public void setAdjustedBankBalance(BigDecimal adjustedBankBalance) { this.adjustedBankBalance = adjustedBankBalance; }

    public BigDecimal getReconciledDifference() { return reconciledDifference; }
    public void setReconciledDifference(BigDecimal reconciledDifference) { this.reconciledDifference = reconciledDifference; }

    public String getFinalizedBy() { return finalizedBy; }
    public void setFinalizedBy(String finalizedBy) { this.finalizedBy = finalizedBy; }

    public Instant getFinalizedAt() { return finalizedAt; }
    public void setFinalizedAt(Instant finalizedAt) { this.finalizedAt = finalizedAt; }

    public String getFinalizationIdempotencyKey() { return finalizationIdempotencyKey; }
    public void setFinalizationIdempotencyKey(String finalizationIdempotencyKey) { this.finalizationIdempotencyKey = finalizationIdempotencyKey; }

    public boolean isReplayed() { return replayed; }
    public void setReplayed(boolean replayed) { this.replayed = replayed; }

    public List<AttachedImportSummary> getAttachedImports() { return attachedImports; }
    public void setAttachedImports(List<AttachedImportSummary> attachedImports) { this.attachedImports = attachedImports; }

    public List<AttachedMatchSummary> getFinalizedMatches() { return finalizedMatches; }
    public void setFinalizedMatches(List<AttachedMatchSummary> finalizedMatches) { this.finalizedMatches = finalizedMatches; }

    public List<OutstandingItemSnapshot> getOutstandingItems() { return outstandingItems; }
    public void setOutstandingItems(List<OutstandingItemSnapshot> outstandingItems) { this.outstandingItems = outstandingItems; }

    public List<ItemResolutionSnapshot> getItemResolutions() { return itemResolutions; }
    public void setItemResolutions(List<ItemResolutionSnapshot> itemResolutions) { this.itemResolutions = itemResolutions; }

    public List<DuplicateDispositionSnapshot> getDuplicateDispositions() { return duplicateDispositions; }
    public void setDuplicateDispositions(List<DuplicateDispositionSnapshot> duplicateDispositions) { this.duplicateDispositions = duplicateDispositions; }

    public static class OutstandingItemSnapshot {
        private UUID id;
        private UUID originSessionId;
        private UUID rootOutstandingItemId;
        private UUID carriedFromOutstandingItemId;
        private UUID journalLineId;
        private UUID pairedJournalLineId;
        private String classification;
        private BigDecimal itemAmount;
        private Instant createdAt;

        public UUID getId() { return id; }
        public void setId(UUID id) { this.id = id; }

        public UUID getOriginSessionId() { return originSessionId; }
        public void setOriginSessionId(UUID originSessionId) { this.originSessionId = originSessionId; }

        public UUID getRootOutstandingItemId() { return rootOutstandingItemId; }
        public void setRootOutstandingItemId(UUID rootOutstandingItemId) { this.rootOutstandingItemId = rootOutstandingItemId; }

        public UUID getCarriedFromOutstandingItemId() { return carriedFromOutstandingItemId; }
        public void setCarriedFromOutstandingItemId(UUID carriedFromOutstandingItemId) { this.carriedFromOutstandingItemId = carriedFromOutstandingItemId; }

        public UUID getJournalLineId() { return journalLineId; }
        public void setJournalLineId(UUID journalLineId) { this.journalLineId = journalLineId; }

        public UUID getPairedJournalLineId() { return pairedJournalLineId; }
        public void setPairedJournalLineId(UUID pairedJournalLineId) { this.pairedJournalLineId = pairedJournalLineId; }

        public String getClassification() { return classification; }
        public void setClassification(String classification) { this.classification = classification; }

        public BigDecimal getItemAmount() { return itemAmount; }
        public void setItemAmount(BigDecimal itemAmount) { this.itemAmount = itemAmount; }

        public Instant getCreatedAt() { return createdAt; }
        public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    }

    public static class ItemResolutionSnapshot {
        private UUID id;
        private UUID outstandingItemId;
        private UUID resolvedInSessionId;
        private String resolutionType;
        private UUID journalLineId;
        private BigDecimal resolvedAmount;
        private UUID carriedToItemId;
        private UUID clearingMatchId;
        private Instant resolvedAt;

        public UUID getId() { return id; }
        public void setId(UUID id) { this.id = id; }

        public UUID getOutstandingItemId() { return outstandingItemId; }
        public void setOutstandingItemId(UUID outstandingItemId) { this.outstandingItemId = outstandingItemId; }

        public UUID getResolvedInSessionId() { return resolvedInSessionId; }
        public void setResolvedInSessionId(UUID resolvedInSessionId) { this.resolvedInSessionId = resolvedInSessionId; }

        public String getResolutionType() { return resolutionType; }
        public void setResolutionType(String resolutionType) { this.resolutionType = resolutionType; }

        public UUID getJournalLineId() { return journalLineId; }
        public void setJournalLineId(UUID journalLineId) { this.journalLineId = journalLineId; }

        public BigDecimal getResolvedAmount() { return resolvedAmount; }
        public void setResolvedAmount(BigDecimal resolvedAmount) { this.resolvedAmount = resolvedAmount; }

        public UUID getCarriedToItemId() { return carriedToItemId; }
        public void setCarriedToItemId(UUID carriedToItemId) { this.carriedToItemId = carriedToItemId; }

        public UUID getClearingMatchId() { return clearingMatchId; }
        public void setClearingMatchId(UUID clearingMatchId) { this.clearingMatchId = clearingMatchId; }

        public Instant getResolvedAt() { return resolvedAt; }
        public void setResolvedAt(Instant resolvedAt) { this.resolvedAt = resolvedAt; }
    }

    public static class DuplicateDispositionSnapshot {
        private UUID statementLineId;
        private String classification;
        private String notes;
        private String classifiedBy;
        private Instant classifiedAt;

        public UUID getStatementLineId() { return statementLineId; }
        public void setStatementLineId(UUID statementLineId) { this.statementLineId = statementLineId; }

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
