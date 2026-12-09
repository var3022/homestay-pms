package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.ReconciliationSessionStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public class FinanceReconciliationSessionPreviewResponse {

    private UUID sessionId;
    private UUID propertyId;
    private UUID bankAccountId;
    private UUID glAccountId;
    private String currency;
    private LocalDate periodStart;
    private LocalDate periodEnd;
    private ReconciliationSessionStatus sessionStatus;

    private BigDecimal statementOpeningBalance;
    private BigDecimal statementClosingBalance;
    private BigDecimal actualGlBookBalance;

    private BigDecimal draftDepositsInTransitTotal;
    private BigDecimal draftUnpresentedPaymentsTotal;
    private BigDecimal draftUnrecordedBankCreditsTotal;
    private BigDecimal draftUnrecordedBankDebitsTotal;

    private BigDecimal adjustedBankBalance;
    private BigDecimal adjustedBookBalance;
    private BigDecimal reconciledDifference;

    private int attachedImportCount;
    private int activeMatchedCount;
    private int unmatchedStatementLineCount;
    private int unmatchedGlLineCount;
    private int duplicateWarningCount;
    private boolean readyToFinalize;
    private List<String> blockers;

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

    public ReconciliationSessionStatus getSessionStatus() { return sessionStatus; }
    public void setSessionStatus(ReconciliationSessionStatus sessionStatus) { this.sessionStatus = sessionStatus; }

    public BigDecimal getStatementOpeningBalance() { return statementOpeningBalance; }
    public void setStatementOpeningBalance(BigDecimal statementOpeningBalance) { this.statementOpeningBalance = statementOpeningBalance; }

    public BigDecimal getStatementClosingBalance() { return statementClosingBalance; }
    public void setStatementClosingBalance(BigDecimal statementClosingBalance) { this.statementClosingBalance = statementClosingBalance; }

    public BigDecimal getActualGlBookBalance() { return actualGlBookBalance; }
    public void setActualGlBookBalance(BigDecimal actualGlBookBalance) { this.actualGlBookBalance = actualGlBookBalance; }

    public BigDecimal getDraftDepositsInTransitTotal() { return draftDepositsInTransitTotal; }
    public void setDraftDepositsInTransitTotal(BigDecimal draftDepositsInTransitTotal) { this.draftDepositsInTransitTotal = draftDepositsInTransitTotal; }

    public BigDecimal getDraftUnpresentedPaymentsTotal() { return draftUnpresentedPaymentsTotal; }
    public void setDraftUnpresentedPaymentsTotal(BigDecimal draftUnpresentedPaymentsTotal) { this.draftUnpresentedPaymentsTotal = draftUnpresentedPaymentsTotal; }

    public BigDecimal getDraftUnrecordedBankCreditsTotal() { return draftUnrecordedBankCreditsTotal; }
    public void setDraftUnrecordedBankCreditsTotal(BigDecimal draftUnrecordedBankCreditsTotal) { this.draftUnrecordedBankCreditsTotal = draftUnrecordedBankCreditsTotal; }

    public BigDecimal getDraftUnrecordedBankDebitsTotal() { return draftUnrecordedBankDebitsTotal; }
    public void setDraftUnrecordedBankDebitsTotal(BigDecimal draftUnrecordedBankDebitsTotal) { this.draftUnrecordedBankDebitsTotal = draftUnrecordedBankDebitsTotal; }

    public BigDecimal getAdjustedBankBalance() { return adjustedBankBalance; }
    public void setAdjustedBankBalance(BigDecimal adjustedBankBalance) { this.adjustedBankBalance = adjustedBankBalance; }

    public BigDecimal getAdjustedBookBalance() { return adjustedBookBalance; }
    public void setAdjustedBookBalance(BigDecimal adjustedBookBalance) { this.adjustedBookBalance = adjustedBookBalance; }

    public BigDecimal getReconciledDifference() { return reconciledDifference; }
    public void setReconciledDifference(BigDecimal reconciledDifference) { this.reconciledDifference = reconciledDifference; }

    public int getAttachedImportCount() { return attachedImportCount; }
    public void setAttachedImportCount(int attachedImportCount) { this.attachedImportCount = attachedImportCount; }

    public int getActiveMatchedCount() { return activeMatchedCount; }
    public void setActiveMatchedCount(int activeMatchedCount) { this.activeMatchedCount = activeMatchedCount; }

    public int getUnmatchedStatementLineCount() { return unmatchedStatementLineCount; }
    public void setUnmatchedStatementLineCount(int unmatchedStatementLineCount) { this.unmatchedStatementLineCount = unmatchedStatementLineCount; }

    public int getUnmatchedGlLineCount() { return unmatchedGlLineCount; }
    public void setUnmatchedGlLineCount(int unmatchedGlLineCount) { this.unmatchedGlLineCount = unmatchedGlLineCount; }

    public int getDuplicateWarningCount() { return duplicateWarningCount; }
    public void setDuplicateWarningCount(int duplicateWarningCount) { this.duplicateWarningCount = duplicateWarningCount; }

    public boolean isReadyToFinalize() { return readyToFinalize; }
    public void setReadyToFinalize(boolean readyToFinalize) { this.readyToFinalize = readyToFinalize; }

    public List<String> getBlockers() { return blockers; }
    public void setBlockers(List<String> blockers) { this.blockers = blockers; }
}
