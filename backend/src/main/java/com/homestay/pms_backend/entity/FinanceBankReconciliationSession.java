package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.ReconciliationSessionStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "finance_bank_reconciliation_sessions")
public class FinanceBankReconciliationSession {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "property_id", nullable = false, updatable = false)
    private UUID propertyId;

    @Column(name = "bank_account_id", nullable = false, updatable = false)
    private UUID bankAccountId;

    @Column(name = "gl_account_id", nullable = false, updatable = false)
    private UUID glAccountId;

    @Column(name = "currency", nullable = false, updatable = false, length = 3)
    private String currency;

    @Column(name = "period_start", nullable = false, updatable = false)
    private LocalDate periodStart;

    @Column(name = "period_end", nullable = false, updatable = false)
    private LocalDate periodEnd;

    @Column(name = "statement_opening_balance", nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal statementOpeningBalance;

    @Column(name = "statement_closing_balance", nullable = false, updatable = false, precision = 18, scale = 2)
    private BigDecimal statementClosingBalance;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ReconciliationSessionStatus status;

    @Column(name = "idempotency_key", nullable = false, updatable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, updatable = false, length = 64, columnDefinition = "char(64)")
    private String requestFingerprint;

    @Column(name = "notes", updatable = false, length = 500)
    private String notes;

    @Column(name = "created_by", nullable = false, updatable = false, length = 100)
    private String createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "cancelled_by", length = 100)
    private String cancelledBy;

    @Column(name = "cancelled_at")
    private Instant cancelledAt;

    @Column(name = "cancel_reason", length = 255)
    private String cancelReason;

    @Column(name = "finalized_by", length = 100)
    private String finalizedBy;

    @Column(name = "finalized_at")
    private Instant finalizedAt;

    @Column(name = "finalization_idempotency_key", length = 128)
    private String finalizationIdempotencyKey;

    @Column(name = "actual_gl_book_balance", precision = 18, scale = 2)
    private BigDecimal actualGlBookBalance;

    @Column(name = "verified_deposits_in_transit_total", precision = 18, scale = 2)
    private BigDecimal verifiedDepositsInTransitTotal;

    @Column(name = "verified_unpresented_payments_total", precision = 18, scale = 2)
    private BigDecimal verifiedUnpresentedPaymentsTotal;

    @Column(name = "adjusted_bank_balance", precision = 18, scale = 2)
    private BigDecimal adjustedBankBalance;

    @Column(name = "reconciled_difference", precision = 18, scale = 2)
    private BigDecimal reconciledDifference;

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

    public String getIdempotencyKey() { return idempotencyKey; }
    public void setIdempotencyKey(String idempotencyKey) { this.idempotencyKey = idempotencyKey; }

    public String getRequestFingerprint() { return requestFingerprint; }
    public void setRequestFingerprint(String requestFingerprint) { this.requestFingerprint = requestFingerprint; }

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

    public String getFinalizedBy() { return finalizedBy; }
    public void setFinalizedBy(String finalizedBy) { this.finalizedBy = finalizedBy; }

    public Instant getFinalizedAt() { return finalizedAt; }
    public void setFinalizedAt(Instant finalizedAt) { this.finalizedAt = finalizedAt; }

    public String getFinalizationIdempotencyKey() { return finalizationIdempotencyKey; }
    public void setFinalizationIdempotencyKey(String finalizationIdempotencyKey) { this.finalizationIdempotencyKey = finalizationIdempotencyKey; }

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
}
