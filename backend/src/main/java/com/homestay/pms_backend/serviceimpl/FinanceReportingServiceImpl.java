package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.response.FinanceDashboardResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.FinanceDashboardPreset;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.service.FinanceReportingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * Read-only implementation of property-scoped finance reporting backed by V7 general ledger tables.
 * Uses je.status IN ('POSTED', 'REVERSED') so posted entries and their reversing entries net accurately
 * according to their respective accounting_date, while excluding DRAFT entries.
 */
@Service
public class FinanceReportingServiceImpl implements FinanceReportingService {

    private static final long MAX_CUSTOM_RANGE_DAYS = 1830L;

    private static final String MAPPING_CASH = "USALI_CASH";
    private static final String MAPPING_BANK = "USALI_BANK_MAIN";
    private static final String MAPPING_CLEARING = "USALI_CLEARING";
    private static final String MAPPING_GUEST_AR = "USALI_GUEST_AR";
    private static final String MAPPING_AP = "USALI_AP";
    private static final String MAPPING_ADV_DEPOSIT = "USALI_ADV_DEPOSIT";
    private static final String MAPPING_OWNER_EQUITY = "USALI_OWNER_EQUITY";
    private static final String MAPPING_ROOM_REV = "USALI_ROOM_REV";
    private static final String MAPPING_DEPRECIATION_EXP = "USALI_DEPRECIATION_EXPENSE";
    private static final String MAPPING_ACCUM_DEPRECIATION = "USALI_ACCUM_DEPRECIATION";

    private static final Set<String> REQUIRED_MAPPINGS = Set.of(
            MAPPING_CASH,
            MAPPING_BANK,
            MAPPING_CLEARING,
            MAPPING_GUEST_AR,
            MAPPING_AP,
            MAPPING_ADV_DEPOSIT,
            MAPPING_OWNER_EQUITY,
            MAPPING_ROOM_REV,
            MAPPING_DEPRECIATION_EXP,
            MAPPING_ACCUM_DEPRECIATION
    );

    private final PropertyRepository propertyRepository;
    private final NamedParameterJdbcTemplate namedJdbcTemplate;

    @Autowired
    public FinanceReportingServiceImpl(
            PropertyRepository propertyRepository,
            NamedParameterJdbcTemplate namedJdbcTemplate
    ) {
        this.propertyRepository = Objects.requireNonNull(propertyRepository);
        this.namedJdbcTemplate = Objects.requireNonNull(namedJdbcTemplate);
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceDashboardResponse getDashboard(
            UUID propertyId,
            String presetRaw,
            String fromRaw,
            String toRaw,
            String asOfRaw
    ) {
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        ZoneId propertyZone = resolvePropertyZone(property);
        String baseCurrency = loadFinancialCurrency(propertyId);

        ResolvedDateWindow dates = resolveDateWindow(presetRaw, fromRaw, toRaw, asOfRaw, propertyZone);
        LocalDate maxDate = dates.to().isAfter(dates.asOf()) ? dates.to() : dates.asOf();

        List<AccountAggregateRow> rows = queryAccountAggregates(propertyId, dates.from(), dates.to(), dates.asOf(), maxDate);
        validateRequiredMappings(propertyId, rows);

        Map<String, AccountAggregateRow> byMapping = new HashMap<>();
        for (AccountAggregateRow row : rows) {
            if (row.standardMappingCode() != null && !row.standardMappingCode().isBlank()) {
                byMapping.put(row.standardMappingCode(), row);
            }
        }

        // Period P&L metrics (accounting_date BETWEEN from AND to)
        BigDecimal roomRevenue = scale(byMapping.get(MAPPING_ROOM_REV).periodCreditMinusDebit());
        BigDecimal totalOperatingRevenue = zero();
        BigDecimal operatingExpensesExcludingDepreciation = zero();
        BigDecimal depreciationExpense = scale(byMapping.get(MAPPING_DEPRECIATION_EXP).periodDebitMinusCredit());

        // As-of Balance Sheet & trial-balance totals (accounting_date <= asOf)
        BigDecimal fixedAssetGrossCost = zero();
        BigDecimal totalAssets = zero();
        BigDecimal totalLiabilities = zero();
        BigDecimal equityAccountsBalance = zero();
        BigDecimal totalRevenueAsOf = zero();
        BigDecimal totalExpenseAsOf = zero();

        BigDecimal periodDebitTotal = zero();
        BigDecimal periodCreditTotal = zero();
        BigDecimal asOfDebitTotal = zero();
        BigDecimal asOfCreditTotal = zero();

        for (AccountAggregateRow row : rows) {
            periodDebitTotal = periodDebitTotal.add(row.periodDebit());
            periodCreditTotal = periodCreditTotal.add(row.periodCredit());
            asOfDebitTotal = asOfDebitTotal.add(row.asOfDebit());
            asOfCreditTotal = asOfCreditTotal.add(row.asOfCredit());

            switch (row.accountType()) {
                case "REVENUE" -> {
                    totalOperatingRevenue = totalOperatingRevenue.add(row.periodCreditMinusDebit());
                    totalRevenueAsOf = totalRevenueAsOf.add(row.asOfCreditMinusDebit());
                }
                case "EXPENSE" -> {
                    if (!MAPPING_DEPRECIATION_EXP.equals(row.standardMappingCode())) {
                        operatingExpensesExcludingDepreciation =
                                operatingExpensesExcludingDepreciation.add(row.periodDebitMinusCredit());
                    }
                    totalExpenseAsOf = totalExpenseAsOf.add(row.asOfDebitMinusCredit());
                }
                case "ASSET" -> {
                    totalAssets = totalAssets.add(row.asOfDebitMinusCredit());
                    if ("FIXED_ASSET".equals(row.accountCategory()) && !row.isContra()) {
                        fixedAssetGrossCost = fixedAssetGrossCost.add(row.asOfDebitMinusCredit());
                    }
                }
                case "LIABILITY" -> totalLiabilities = totalLiabilities.add(row.asOfCreditMinusDebit());
                case "EQUITY" -> equityAccountsBalance = equityAccountsBalance.add(row.asOfCreditMinusDebit());
                default -> throw new BusinessValidationException("Unsupported finance account type: " + row.accountType());
            }
        }

        totalOperatingRevenue = scale(totalOperatingRevenue);
        operatingExpensesExcludingDepreciation = scale(operatingExpensesExcludingDepreciation);
        BigDecimal operatingResultBeforeDepreciation = scale(totalOperatingRevenue.subtract(operatingExpensesExcludingDepreciation));
        BigDecimal netAccountingProfit = scale(operatingResultBeforeDepreciation.subtract(depreciationExpense));

        BigDecimal cash = scale(byMapping.get(MAPPING_CASH).asOfDebitMinusCredit());
        BigDecimal bank = scale(byMapping.get(MAPPING_BANK).asOfDebitMinusCredit());
        BigDecimal clearing = scale(byMapping.get(MAPPING_CLEARING).asOfDebitMinusCredit());
        BigDecimal guestAr = scale(byMapping.get(MAPPING_GUEST_AR).asOfDebitMinusCredit());
        BigDecimal unappliedAdvances = scale(byMapping.get(MAPPING_ADV_DEPOSIT).asOfCreditMinusDebit());
        BigDecimal accountsPayable = scale(byMapping.get(MAPPING_AP).asOfCreditMinusDebit());
        BigDecimal ownerCapital = scale(byMapping.get(MAPPING_OWNER_EQUITY).asOfCreditMinusDebit());

        fixedAssetGrossCost = scale(fixedAssetGrossCost);
        BigDecimal accumulatedDepreciation = scale(byMapping.get(MAPPING_ACCUM_DEPRECIATION).asOfCreditMinusDebit());
        BigDecimal fixedAssetNetBookValue = scale(fixedAssetGrossCost.subtract(accumulatedDepreciation));

        totalAssets = scale(totalAssets);
        totalLiabilities = scale(totalLiabilities);
        equityAccountsBalance = scale(equityAccountsBalance);
        BigDecimal unclosedNetEarningsAsOf = scale(totalRevenueAsOf.subtract(totalExpenseAsOf));

        periodDebitTotal = scale(periodDebitTotal);
        periodCreditTotal = scale(periodCreditTotal);
        asOfDebitTotal = scale(asOfDebitTotal);
        asOfCreditTotal = scale(asOfCreditTotal);

        BigDecimal trialBalanceDifference = scale(asOfDebitTotal.subtract(asOfCreditTotal));
        boolean trialBalanceBalanced =
                trialBalanceDifference.compareTo(BigDecimal.ZERO) == 0
                        && periodDebitTotal.compareTo(periodCreditTotal) == 0;

        BigDecimal balanceSheetEquationDifference = scale(
                totalAssets.subtract(totalLiabilities.add(equityAccountsBalance).add(unclosedNetEarningsAsOf))
        );
        boolean balanceSheetBalanced = balanceSheetEquationDifference.compareTo(BigDecimal.ZERO) == 0;

        SubledgerTotals subledger = queryGuestSubledgerTotals(propertyId, dates.asOf());
        BigDecimal guestArSubledgerDifference = scale(guestAr.subtract(subledger.guestAr()));
        BigDecimal unappliedAdvancesSubledgerDifference = scale(unappliedAdvances.subtract(subledger.unappliedAdvances()));

        FinanceDashboardResponse response = new FinanceDashboardResponse();

        FinanceDashboardResponse.Metadata metadata = new FinanceDashboardResponse.Metadata();
        metadata.setPropertyId(property.getId());
        metadata.setPropertyName(property.getName());
        metadata.setCurrency(baseCurrency);
        metadata.setPropertyTimezone(propertyZone.getId());
        metadata.setPreset(dates.preset());
        metadata.setFrom(dates.from());
        metadata.setTo(dates.to());
        metadata.setAsOf(dates.asOf());
        response.setMetadata(metadata);

        FinanceDashboardResponse.PeriodMetrics periodMetrics = new FinanceDashboardResponse.PeriodMetrics();
        periodMetrics.setRoomRevenue(roomRevenue);
        periodMetrics.setTotalOperatingRevenue(totalOperatingRevenue);
        periodMetrics.setOperatingExpensesExcludingDepreciation(operatingExpensesExcludingDepreciation);
        periodMetrics.setDepreciationExpense(depreciationExpense);
        periodMetrics.setOperatingResultBeforeDepreciation(operatingResultBeforeDepreciation);
        periodMetrics.setNetAccountingProfit(netAccountingProfit);
        response.setPeriodMetrics(periodMetrics);

        FinanceDashboardResponse.AsOfBalances asOfBalances = new FinanceDashboardResponse.AsOfBalances();
        asOfBalances.setCash(cash);
        asOfBalances.setBank(bank);
        asOfBalances.setPaymentGatewayClearing(clearing);
        asOfBalances.setGuestAr(guestAr);
        asOfBalances.setUnappliedGuestAdvances(unappliedAdvances);
        asOfBalances.setAccountsPayable(accountsPayable);
        asOfBalances.setOwnerCapitalContributions(ownerCapital);
        asOfBalances.setFixedAssetGrossCost(fixedAssetGrossCost);
        asOfBalances.setAccumulatedDepreciation(accumulatedDepreciation);
        asOfBalances.setFixedAssetNetBookValue(fixedAssetNetBookValue);
        asOfBalances.setTotalAssets(totalAssets);
        asOfBalances.setTotalLiabilities(totalLiabilities);
        asOfBalances.setEquityAccountsBalance(equityAccountsBalance);
        asOfBalances.setUnclosedNetEarningsAsOf(unclosedNetEarningsAsOf);
        response.setAsOfBalances(asOfBalances);

        FinanceDashboardResponse.Reconciliation reconciliation = new FinanceDashboardResponse.Reconciliation();
        reconciliation.setPeriodDebitTotal(periodDebitTotal);
        reconciliation.setPeriodCreditTotal(periodCreditTotal);
        reconciliation.setAsOfDebitTotal(asOfDebitTotal);
        reconciliation.setAsOfCreditTotal(asOfCreditTotal);
        reconciliation.setTrialBalanceDifference(trialBalanceDifference);
        reconciliation.setTrialBalanceBalanced(trialBalanceBalanced);
        reconciliation.setBalanceSheetEquationDifference(balanceSheetEquationDifference);
        reconciliation.setBalanceSheetBalanced(balanceSheetBalanced);
        reconciliation.setGuestArSubledgerDifference(guestArSubledgerDifference);
        reconciliation.setGuestArSubledgerReconciled(guestArSubledgerDifference.compareTo(BigDecimal.ZERO) == 0);
        reconciliation.setUnappliedAdvancesSubledgerDifference(unappliedAdvancesSubledgerDifference);
        reconciliation.setUnappliedAdvancesSubledgerReconciled(
                unappliedAdvancesSubledgerDifference.compareTo(BigDecimal.ZERO) == 0
        );
        response.setReconciliation(reconciliation);

        return response;
    }

    private ZoneId resolvePropertyZone(Property property) {
        if (property.getTimezone() == null || property.getTimezone().isBlank()) {
            throw new BusinessValidationException("Property " + property.getId() + " does not have a configured timezone.");
        }
        try {
            return ZoneId.of(property.getTimezone().trim());
        } catch (Exception ex) {
            throw new BusinessValidationException("Property " + property.getId() + " has an invalid timezone: " + property.getTimezone());
        }
    }

    private String loadFinancialCurrency(UUID propertyId) {
        String sql = "SELECT base_currency FROM property_financial_settings WHERE property_id = :propertyId";
        List<String> currencies = namedJdbcTemplate.query(
                sql,
                new MapSqlParameterSource("propertyId", propertyId),
                (rs, rowNum) -> rs.getString("base_currency")
        );
        if (currencies.isEmpty() || currencies.get(0) == null || currencies.get(0).isBlank()) {
            throw new BusinessValidationException("Financial settings are not configured for property: " + propertyId);
        }
        return currencies.get(0).trim();
    }

    private ResolvedDateWindow resolveDateWindow(
            String presetRaw,
            String fromRaw,
            String toRaw,
            String asOfRaw,
            ZoneId propertyZone
    ) {
        FinanceDashboardPreset preset = parsePreset(presetRaw);
        LocalDate propertyToday = LocalDate.now(propertyZone);

        LocalDate from;
        LocalDate to;

        if (preset == FinanceDashboardPreset.CUSTOM) {
            from = parseDate(fromRaw, "from", true);
            to = parseDate(toRaw, "to", true);
            if (from.isAfter(to)) {
                throw new BusinessValidationException("'from' date (" + from + ") must not be after 'to' date (" + to + ").");
            }
            if (ChronoUnit.DAYS.between(from, to) > MAX_CUSTOM_RANGE_DAYS) {
                throw new BusinessValidationException(
                        "Custom date range must not exceed " + MAX_CUSTOM_RANGE_DAYS + " days."
                );
            }
        } else {
            if ((fromRaw != null && !fromRaw.isBlank()) || (toRaw != null && !toRaw.isBlank())) {
                throw new BusinessValidationException("'from' and 'to' parameters are only valid when preset=CUSTOM.");
            }
            switch (preset) {
                case TODAY -> {
                    from = propertyToday;
                    to = propertyToday;
                }
                case THIS_MONTH -> {
                    from = propertyToday.withDayOfMonth(1);
                    to = propertyToday;
                }
                case LAST_MONTH -> {
                    LocalDate prevMonth = propertyToday.minusMonths(1);
                    from = prevMonth.withDayOfMonth(1);
                    to = prevMonth.withDayOfMonth(prevMonth.lengthOfMonth());
                }
                default -> throw new BusinessValidationException("Unsupported preset: " + preset);
            }
        }

        LocalDate asOf = parseDate(asOfRaw, "asOf", false);
        if (asOf == null) {
            asOf = to.isBefore(propertyToday) ? to : propertyToday;
        }

        return new ResolvedDateWindow(preset, from, to, asOf);
    }

    private FinanceDashboardPreset parsePreset(String presetRaw) {
        if (presetRaw == null || presetRaw.isBlank()) {
            return FinanceDashboardPreset.THIS_MONTH;
        }
        try {
            return FinanceDashboardPreset.valueOf(presetRaw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            throw new BusinessValidationException(
                    "Invalid preset '" + presetRaw + "'. Supported presets: TODAY, THIS_MONTH, LAST_MONTH, CUSTOM."
            );
        }
    }

    private LocalDate parseDate(String raw, String fieldName, boolean required) {
        if (raw == null || raw.isBlank()) {
            if (required) {
                throw new BusinessValidationException("'" + fieldName + "' date (YYYY-MM-DD) is required.");
            }
            return null;
        }
        try {
            return LocalDate.parse(raw.trim());
        } catch (DateTimeParseException ex) {
            throw new BusinessValidationException("Invalid '" + fieldName + "' date format (expected YYYY-MM-DD): " + raw);
        }
    }

    private List<AccountAggregateRow> queryAccountAggregates(
            UUID propertyId,
            LocalDate from,
            LocalDate to,
            LocalDate asOf,
            LocalDate maxDate
    ) {
        String sql = """
                SELECT
                    a.id AS account_id,
                    a.account_code,
                    a.account_type,
                    a.account_category,
                    a.is_contra,
                    a.standard_mapping_code,
                    COALESCE(SUM(CASE WHEN je.accounting_date BETWEEN :fromDate AND :toDate THEN jl.debit_amount ELSE 0 END), 0) AS period_debit,
                    COALESCE(SUM(CASE WHEN je.accounting_date BETWEEN :fromDate AND :toDate THEN jl.credit_amount ELSE 0 END), 0) AS period_credit,
                    COALESCE(SUM(CASE WHEN je.accounting_date <= :asOfDate THEN jl.debit_amount ELSE 0 END), 0) AS as_of_debit,
                    COALESCE(SUM(CASE WHEN je.accounting_date <= :asOfDate THEN jl.credit_amount ELSE 0 END), 0) AS as_of_credit
                FROM finance_accounts a
                LEFT JOIN finance_journal_lines jl
                    ON jl.property_id = a.property_id
                   AND jl.account_id = a.id
                LEFT JOIN finance_journal_entries je
                    ON je.property_id = jl.property_id
                   AND je.id = jl.journal_entry_id
                   AND je.status IN ('POSTED', 'REVERSED')
                   AND je.accounting_date <= :maxDate
                WHERE a.property_id = :propertyId
                GROUP BY a.id, a.account_code, a.account_type, a.account_category, a.is_contra, a.standard_mapping_code
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("propertyId", propertyId)
                .addValue("fromDate", Date.valueOf(from))
                .addValue("toDate", Date.valueOf(to))
                .addValue("asOfDate", Date.valueOf(asOf))
                .addValue("maxDate", Date.valueOf(maxDate));

        return namedJdbcTemplate.query(sql, params, (rs, rowNum) -> new AccountAggregateRow(
                rs.getObject("account_id", UUID.class),
                rs.getString("account_code"),
                rs.getString("account_type"),
                rs.getString("account_category"),
                rs.getBoolean("is_contra"),
                rs.getString("standard_mapping_code"),
                rs.getBigDecimal("period_debit"),
                rs.getBigDecimal("period_credit"),
                rs.getBigDecimal("as_of_debit"),
                rs.getBigDecimal("as_of_credit")
        ));
    }

    private void validateRequiredMappings(UUID propertyId, List<AccountAggregateRow> rows) {
        Map<String, Integer> counts = new HashMap<>();
        for (AccountAggregateRow row : rows) {
            String code = row.standardMappingCode();
            if (code != null && REQUIRED_MAPPINGS.contains(code)) {
                counts.merge(code, 1, Integer::sum);
            }
        }
        for (String required : REQUIRED_MAPPINGS) {
            int count = counts.getOrDefault(required, 0);
            if (count == 0) {
                throw new BusinessValidationException(
                        "Required finance account mapping '" + required + "' is missing for property: " + propertyId
                );
            }
            if (count > 1) {
                throw new BusinessValidationException(
                        "Ambiguous finance account mapping '" + required + "' (" + count + " accounts) for property: " + propertyId
                );
            }
        }
    }

    private SubledgerTotals queryGuestSubledgerTotals(UUID propertyId, LocalDate asOf) {
        String sql = """
                SELECT
                    (SELECT COALESCE(SUM(r.amount), 0)
                     FROM guest_advance_receipts r
                     JOIN finance_journal_entries je
                       ON je.property_id = r.property_id AND je.id = r.journal_entry_id
                     WHERE r.property_id = :propertyId
                       AND r.status = 'POSTED'
                       AND je.accounting_date <= :asOfDate
                       AND (je.status = 'POSTED' OR (je.status = 'REVERSED' AND NOT EXISTS (
                           SELECT 1 FROM finance_journal_entries rev
                           WHERE rev.property_id = je.property_id
                             AND rev.id = je.reversed_by_entry_id
                             AND rev.accounting_date <= :asOfDate
                       )))) AS advance_receipts,
                    (SELECT COALESCE(SUM(c.amount), 0)
                     FROM guest_earned_accommodation_charges c
                     JOIN finance_journal_entries je
                       ON je.property_id = c.property_id AND je.id = c.journal_entry_id
                     WHERE c.property_id = :propertyId
                       AND c.status = 'POSTED'
                       AND je.accounting_date <= :asOfDate
                       AND (je.status = 'POSTED' OR (je.status = 'REVERSED' AND NOT EXISTS (
                           SELECT 1 FROM finance_journal_entries rev
                           WHERE rev.property_id = je.property_id
                             AND rev.id = je.reversed_by_entry_id
                             AND rev.accounting_date <= :asOfDate
                       )))) AS earned_charges,
                    (SELECT COALESCE(SUM(d.amount), 0)
                     FROM guest_deposit_applications d
                     JOIN finance_journal_entries je
                       ON je.property_id = d.property_id AND je.id = d.journal_entry_id
                     WHERE d.property_id = :propertyId
                       AND d.status = 'POSTED'
                       AND je.accounting_date <= :asOfDate
                       AND (je.status = 'POSTED' OR (je.status = 'REVERSED' AND NOT EXISTS (
                           SELECT 1 FROM finance_journal_entries rev
                           WHERE rev.property_id = je.property_id
                             AND rev.id = je.reversed_by_entry_id
                             AND rev.accounting_date <= :asOfDate
                       )))) AS deposit_applications,
                    (SELECT COALESCE(SUM(col.amount), 0)
                     FROM guest_ar_collections col
                     JOIN finance_journal_entries je
                       ON je.property_id = col.property_id AND je.id = col.journal_entry_id
                     WHERE col.property_id = :propertyId
                       AND col.status = 'POSTED'
                       AND je.accounting_date <= :asOfDate
                       AND (je.status = 'POSTED' OR (je.status = 'REVERSED' AND NOT EXISTS (
                           SELECT 1 FROM finance_journal_entries rev
                           WHERE rev.property_id = je.property_id
                             AND rev.id = je.reversed_by_entry_id
                             AND rev.accounting_date <= :asOfDate
                       )))) AS ar_collections
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("propertyId", propertyId)
                .addValue("asOfDate", Date.valueOf(asOf));

        return namedJdbcTemplate.queryForObject(sql, params, (rs, rowNum) -> {
            BigDecimal advances = rs.getBigDecimal("advance_receipts");
            BigDecimal earned = rs.getBigDecimal("earned_charges");
            BigDecimal applied = rs.getBigDecimal("deposit_applications");
            BigDecimal collected = rs.getBigDecimal("ar_collections");
            BigDecimal subledgerAr = earned.subtract(applied).subtract(collected);
            BigDecimal subledgerUnapplied = advances.subtract(applied);
            return new SubledgerTotals(subledgerAr, subledgerUnapplied);
        });
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private record ResolvedDateWindow(
            FinanceDashboardPreset preset,
            LocalDate from,
            LocalDate to,
            LocalDate asOf
    ) {
    }

    private record AccountAggregateRow(
            UUID accountId,
            String accountCode,
            String accountType,
            String accountCategory,
            boolean isContra,
            String standardMappingCode,
            BigDecimal periodDebit,
            BigDecimal periodCredit,
            BigDecimal asOfDebit,
            BigDecimal asOfCredit
    ) {
        BigDecimal periodDebitMinusCredit() {
            return periodDebit.subtract(periodCredit);
        }

        BigDecimal periodCreditMinusDebit() {
            return periodCredit.subtract(periodDebit);
        }

        BigDecimal asOfDebitMinusCredit() {
            return asOfDebit.subtract(asOfCredit);
        }

        BigDecimal asOfCreditMinusDebit() {
            return asOfCredit.subtract(asOfDebit);
        }
    }

    private record SubledgerTotals(
            BigDecimal guestAr,
            BigDecimal unappliedAdvances
    ) {
    }
}
