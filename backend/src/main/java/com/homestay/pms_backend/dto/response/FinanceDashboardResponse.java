package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.FinanceDashboardPreset;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Read-only property-scoped finance dashboard summary derived from posted V7 general ledger entries.
 */
@Getter
@Setter
@NoArgsConstructor
public class FinanceDashboardResponse {

    private Metadata metadata;
    private PeriodMetrics periodMetrics;
    private AsOfBalances asOfBalances;
    private Reconciliation reconciliation;

    @Getter
    @Setter
    @NoArgsConstructor
    public static class Metadata {
        private UUID propertyId;
        private String propertyName;
        private String currency;
        private String propertyTimezone;
        private FinanceDashboardPreset preset;
        private LocalDate from;
        private LocalDate to;
        private LocalDate asOf;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class PeriodMetrics {
        private BigDecimal roomRevenue;
        private BigDecimal totalOperatingRevenue;
        private BigDecimal operatingExpensesExcludingDepreciation;
        private BigDecimal depreciationExpense;
        private BigDecimal operatingResultBeforeDepreciation;
        private BigDecimal netAccountingProfit;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class AsOfBalances {
        private BigDecimal cash;
        private BigDecimal bank;
        private BigDecimal paymentGatewayClearing;
        private BigDecimal guestAr;
        private BigDecimal unappliedGuestAdvances;
        private BigDecimal accountsPayable;
        private BigDecimal ownerCapitalContributions;
        private BigDecimal fixedAssetGrossCost;
        private BigDecimal accumulatedDepreciation;
        private BigDecimal fixedAssetNetBookValue;
        private BigDecimal totalAssets;
        private BigDecimal totalLiabilities;
        private BigDecimal equityAccountsBalance;
        private BigDecimal unclosedNetEarningsAsOf;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class Reconciliation {
        private BigDecimal periodDebitTotal;
        private BigDecimal periodCreditTotal;
        private BigDecimal asOfDebitTotal;
        private BigDecimal asOfCreditTotal;
        private BigDecimal trialBalanceDifference;
        private boolean trialBalanceBalanced;
        private BigDecimal balanceSheetEquationDifference;
        private boolean balanceSheetBalanced;
        private BigDecimal guestArSubledgerDifference;
        private boolean guestArSubledgerReconciled;
        private BigDecimal unappliedAdvancesSubledgerDifference;
        private boolean unappliedAdvancesSubledgerReconciled;
    }
}
