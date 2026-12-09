package com.homestay.pms_backend.dto.request;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

public class FinanceReconciliationSessionCreateRequest {

    @NotNull(message = "periodStart is required")
    private LocalDate periodStart;

    @NotNull(message = "periodEnd is required")
    private LocalDate periodEnd;

    @NotNull(message = "statementOpeningBalance is required")
    private BigDecimal statementOpeningBalance;

    @NotNull(message = "statementClosingBalance is required")
    private BigDecimal statementClosingBalance;

    @Size(max = 500, message = "notes must not exceed 500 characters")
    private String notes;

    public LocalDate getPeriodStart() { return periodStart; }
    public void setPeriodStart(LocalDate periodStart) { this.periodStart = periodStart; }

    public LocalDate getPeriodEnd() { return periodEnd; }
    public void setPeriodEnd(LocalDate periodEnd) { this.periodEnd = periodEnd; }

    public BigDecimal getStatementOpeningBalance() { return statementOpeningBalance; }
    public void setStatementOpeningBalance(BigDecimal statementOpeningBalance) { this.statementOpeningBalance = statementOpeningBalance; }

    public BigDecimal getStatementClosingBalance() { return statementClosingBalance; }
    public void setStatementClosingBalance(BigDecimal statementClosingBalance) { this.statementClosingBalance = statementClosingBalance; }

    public String getNotes() { return notes; }
    public void setNotes(String notes) { this.notes = notes; }
}
