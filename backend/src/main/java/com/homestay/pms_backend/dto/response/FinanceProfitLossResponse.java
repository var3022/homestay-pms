package com.homestay.pms_backend.dto.response;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Read-only property-scoped Profit & Loss statement derived from posted V7 general ledger entries.
 */
@Getter
@Setter
@NoArgsConstructor
public class FinanceProfitLossResponse {

    private Metadata metadata;
    private List<AccountLine> revenueAccounts;
    private BigDecimal totalRevenue;
    private List<AccountLine> operatingExpenseAccounts;
    private BigDecimal operatingExpensesExcludingDepreciation;
    private List<AccountLine> depreciationAccounts;
    private BigDecimal depreciationExpense;
    private BigDecimal totalExpenses;
    private BigDecimal operatingResultBeforeDepreciation;
    private BigDecimal netAccountingProfit;

    @Getter
    @Setter
    @NoArgsConstructor
    public static class Metadata {
        private UUID propertyId;
        private String propertyName;
        private String currency;
        private String propertyTimezone;
        private LocalDate from;
        private LocalDate to;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class AccountLine {
        private UUID accountId;
        private String accountCode;
        private String accountName;
        private String accountCategory;
        private String standardMappingCode;
        private boolean contra;
        private boolean active;
        private BigDecimal netAmount;
    }
}
