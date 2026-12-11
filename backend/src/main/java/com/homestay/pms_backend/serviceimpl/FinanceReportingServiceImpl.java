package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.response.FinanceAccountBookResponse;
import com.homestay.pms_backend.dto.response.FinanceDashboardResponse;
import com.homestay.pms_backend.dto.response.FinanceJournalEntriesResponse;
import com.homestay.pms_backend.dto.response.FinanceProfitLossResponse;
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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
    private static final int DEFAULT_JOURNAL_PAGE = 0;
    private static final int DEFAULT_JOURNAL_PAGE_SIZE = 25;
    private static final int DEFAULT_ACCOUNT_BOOK_PAGE_SIZE = 50;
    private static final int MAX_JOURNAL_PAGE_SIZE = 100;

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

    @Override
    @Transactional(readOnly = true)
    public FinanceProfitLossResponse getProfitLoss(
            UUID propertyId,
            String fromRaw,
            String toRaw
    ) {
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        ZoneId propertyZone = resolvePropertyZone(property);
        String baseCurrency = loadFinancialCurrency(propertyId);
        DateRange range = resolveRequiredDateRange(fromRaw, toRaw);

        List<AccountAggregateRow> rows = queryAccountAggregates(
                propertyId,
                range.from(),
                range.to(),
                range.to(),
                range.to()
        );
        validateRequiredMappings(propertyId, rows);

        List<FinanceProfitLossResponse.AccountLine> revenueAccounts = new ArrayList<>();
        List<FinanceProfitLossResponse.AccountLine> operatingExpenseAccounts = new ArrayList<>();
        List<FinanceProfitLossResponse.AccountLine> depreciationAccounts = new ArrayList<>();

        BigDecimal totalRevenue = zero();
        BigDecimal operatingExpensesExcludingDepreciation = zero();
        BigDecimal depreciationExpense = zero();

        List<AccountAggregateRow> sortedRows = rows.stream()
                .sorted(Comparator.comparing(AccountAggregateRow::accountCode))
                .toList();

        for (AccountAggregateRow row : sortedRows) {
            if ("REVENUE".equals(row.accountType())) {
                BigDecimal net = row.periodCreditMinusDebit();
                totalRevenue = totalRevenue.add(net);
                if (row.active() || row.hasPeriodActivity()) {
                    revenueAccounts.add(toProfitLossAccountLine(row, net));
                }
            } else if ("EXPENSE".equals(row.accountType())) {
                BigDecimal net = row.periodDebitMinusCredit();
                if (MAPPING_DEPRECIATION_EXP.equals(row.standardMappingCode())) {
                    depreciationExpense = depreciationExpense.add(net);
                    if (row.active() || row.hasPeriodActivity()) {
                        depreciationAccounts.add(toProfitLossAccountLine(row, net));
                    }
                } else {
                    operatingExpensesExcludingDepreciation = operatingExpensesExcludingDepreciation.add(net);
                    if (row.active() || row.hasPeriodActivity()) {
                        operatingExpenseAccounts.add(toProfitLossAccountLine(row, net));
                    }
                }
            }
        }

        totalRevenue = scale(totalRevenue);
        operatingExpensesExcludingDepreciation = scale(operatingExpensesExcludingDepreciation);
        depreciationExpense = scale(depreciationExpense);
        BigDecimal totalExpenses = scale(operatingExpensesExcludingDepreciation.add(depreciationExpense));
        BigDecimal operatingResultBeforeDepreciation = scale(
                totalRevenue.subtract(operatingExpensesExcludingDepreciation)
        );
        BigDecimal netAccountingProfit = scale(operatingResultBeforeDepreciation.subtract(depreciationExpense));

        FinanceProfitLossResponse.Metadata metadata = new FinanceProfitLossResponse.Metadata();
        metadata.setPropertyId(property.getId());
        metadata.setPropertyName(property.getName());
        metadata.setCurrency(baseCurrency);
        metadata.setPropertyTimezone(propertyZone.getId());
        metadata.setFrom(range.from());
        metadata.setTo(range.to());

        FinanceProfitLossResponse response = new FinanceProfitLossResponse();
        response.setMetadata(metadata);
        response.setRevenueAccounts(revenueAccounts);
        response.setTotalRevenue(totalRevenue);
        response.setOperatingExpenseAccounts(operatingExpenseAccounts);
        response.setOperatingExpensesExcludingDepreciation(operatingExpensesExcludingDepreciation);
        response.setDepreciationAccounts(depreciationAccounts);
        response.setDepreciationExpense(depreciationExpense);
        response.setTotalExpenses(totalExpenses);
        response.setOperatingResultBeforeDepreciation(operatingResultBeforeDepreciation);
        response.setNetAccountingProfit(netAccountingProfit);
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceJournalEntriesResponse getJournalEntries(
            UUID propertyId,
            String fromRaw,
            String toRaw,
            String accountCodeRaw,
            Integer pageRaw,
            Integer sizeRaw
    ) {
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        ZoneId propertyZone = resolvePropertyZone(property);
        String baseCurrency = loadFinancialCurrency(propertyId);
        DateRange range = resolveRequiredDateRange(fromRaw, toRaw);

        int page = pageRaw == null ? DEFAULT_JOURNAL_PAGE : pageRaw;
        int size = sizeRaw == null ? DEFAULT_JOURNAL_PAGE_SIZE : sizeRaw;
        if (page < 0) {
            throw new BusinessValidationException("Parameter 'page' must be greater than or equal to 0.");
        }
        if (size <= 0 || size > MAX_JOURNAL_PAGE_SIZE) {
            throw new BusinessValidationException(
                    "Parameter 'size' must be between 1 and " + MAX_JOURNAL_PAGE_SIZE + "."
            );
        }

        String normalizedAccountCode = null;
        UUID filterAccountId = null;
        if (accountCodeRaw != null && !accountCodeRaw.isBlank()) {
            normalizedAccountCode = accountCodeRaw.trim();
            filterAccountId = resolvePropertyAccountId(propertyId, normalizedAccountCode);
        }

        long totalElements = countMatchingJournalEntries(propertyId, range.from(), range.to(), filterAccountId);
        long totalPagesLong = totalElements == 0 ? 0L : (totalElements + size - 1L) / size;
        int totalPages = totalPagesLong > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) totalPagesLong;
        long offsetLong = (long) page * size;

        List<FinanceJournalEntriesResponse.JournalEntryItem> entries;
        if (totalElements == 0 || offsetLong >= totalElements) {
            entries = List.of();
        } else {
            entries = queryPaginatedJournalEntries(
                    propertyId,
                    range.from(),
                    range.to(),
                    filterAccountId,
                    size,
                    offsetLong
            );
            if (!entries.isEmpty()) {
                attachJournalLines(propertyId, entries);
            }
        }

        FinanceJournalEntriesResponse.Metadata metadata = new FinanceJournalEntriesResponse.Metadata();
        metadata.setPropertyId(property.getId());
        metadata.setPropertyName(property.getName());
        metadata.setCurrency(baseCurrency);
        metadata.setPropertyTimezone(propertyZone.getId());
        metadata.setFrom(range.from());
        metadata.setTo(range.to());
        metadata.setAccountCode(normalizedAccountCode);

        FinanceJournalEntriesResponse response = new FinanceJournalEntriesResponse();
        response.setMetadata(metadata);
        response.setPage(page);
        response.setSize(size);
        response.setTotalElements(totalElements);
        response.setTotalPages(totalPages);
        response.setHasPrevious(page > 0);
        response.setHasNext(page + 1 < totalPages);
        response.setEntries(entries);
        return response;
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceAccountBookResponse getCashbook(
            UUID propertyId,
            String fromRaw,
            String toRaw,
            Integer pageRaw,
            Integer sizeRaw
    ) {
        return getAccountBook(propertyId, fromRaw, toRaw, pageRaw, sizeRaw, "CASH", MAPPING_CASH);
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceAccountBookResponse getBankbook(
            UUID propertyId,
            String fromRaw,
            String toRaw,
            Integer pageRaw,
            Integer sizeRaw
    ) {
        return getAccountBook(propertyId, fromRaw, toRaw, pageRaw, sizeRaw, "BANK", MAPPING_BANK);
    }

    private FinanceAccountBookResponse getAccountBook(
            UUID propertyId,
            String fromRaw,
            String toRaw,
            Integer pageRaw,
            Integer sizeRaw,
            String bookType,
            String mappingCode
    ) {
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        ZoneId propertyZone = resolvePropertyZone(property);
        String baseCurrency = loadFinancialCurrency(propertyId);
        DateRange range = resolveRequiredDateRange(fromRaw, toRaw);

        int page = pageRaw == null ? DEFAULT_JOURNAL_PAGE : pageRaw;
        int size = sizeRaw == null ? DEFAULT_ACCOUNT_BOOK_PAGE_SIZE : sizeRaw;
        if (page < 0) {
            throw new BusinessValidationException("Parameter 'page' must be greater than or equal to 0.");
        }
        if (size <= 0 || size > MAX_JOURNAL_PAGE_SIZE) {
            throw new BusinessValidationException(
                    "Parameter 'size' must be between 1 and " + MAX_JOURNAL_PAGE_SIZE + "."
            );
        }

        MappedAccount account = resolveRequiredMappedAccount(propertyId, mappingCode);
        AccountBookSummaryRow summaryRow = queryAccountBookSummary(propertyId, account.accountId(), range.from(), range.to());

        BigDecimal openingBalance = scale(summaryRow.openingBalance());
        BigDecimal periodDebitTotal = scale(summaryRow.periodDebitTotal());
        BigDecimal periodCreditTotal = scale(summaryRow.periodCreditTotal());
        BigDecimal periodNetMovement = scale(periodDebitTotal.subtract(periodCreditTotal));
        BigDecimal closingBalance = scale(openingBalance.add(periodNetMovement));

        long totalElements = summaryRow.periodLineCount();
        long totalPagesLong = totalElements == 0 ? 0L : (totalElements + size - 1L) / size;
        int totalPages = totalPagesLong > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) totalPagesLong;
        long offsetLong = (long) page * size;

        List<FinanceAccountBookResponse.MovementItem> movements;
        if (totalElements == 0 || offsetLong >= totalElements) {
            movements = List.of();
        } else {
            movements = queryAccountBookMovements(
                    propertyId,
                    account.accountId(),
                    range.from(),
                    range.to(),
                    openingBalance,
                    size,
                    offsetLong
            );
        }

        FinanceAccountBookResponse.Metadata metadata = new FinanceAccountBookResponse.Metadata();
        metadata.setPropertyId(property.getId());
        metadata.setPropertyName(property.getName());
        metadata.setCurrency(baseCurrency);
        metadata.setPropertyTimezone(propertyZone.getId());
        metadata.setBookType(bookType);
        metadata.setAccountId(account.accountId());
        metadata.setAccountCode(account.accountCode());
        metadata.setAccountName(account.accountName());
        metadata.setStandardMappingCode(account.standardMappingCode());
        metadata.setFrom(range.from());
        metadata.setTo(range.to());

        FinanceAccountBookResponse.Summary summary = new FinanceAccountBookResponse.Summary();
        summary.setOpeningBalance(openingBalance);
        summary.setPeriodDebitTotal(periodDebitTotal);
        summary.setPeriodCreditTotal(periodCreditTotal);
        summary.setPeriodNetMovement(periodNetMovement);
        summary.setClosingBalance(closingBalance);

        FinanceAccountBookResponse response = new FinanceAccountBookResponse();
        response.setMetadata(metadata);
        response.setSummary(summary);
        response.setPage(page);
        response.setSize(size);
        response.setTotalElements(totalElements);
        response.setTotalPages(totalPages);
        response.setHasPrevious(page > 0);
        response.setHasNext(page + 1 < totalPages);
        response.setMovements(movements);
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
            DateRange customRange = resolveRequiredDateRange(fromRaw, toRaw);
            from = customRange.from();
            to = customRange.to();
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

    private DateRange resolveRequiredDateRange(String fromRaw, String toRaw) {
        LocalDate from = parseDate(fromRaw, "from", true);
        LocalDate to = parseDate(toRaw, "to", true);
        if (from.isAfter(to)) {
            throw new BusinessValidationException("'from' date (" + from + ") must not be after 'to' date (" + to + ").");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_CUSTOM_RANGE_DAYS) {
            throw new BusinessValidationException(
                    "Custom date range must not exceed " + MAX_CUSTOM_RANGE_DAYS + " days."
            );
        }
        return new DateRange(from, to);
    }

    private FinanceProfitLossResponse.AccountLine toProfitLossAccountLine(AccountAggregateRow row, BigDecimal net) {
        FinanceProfitLossResponse.AccountLine line = new FinanceProfitLossResponse.AccountLine();
        line.setAccountId(row.accountId());
        line.setAccountCode(row.accountCode());
        line.setAccountName(row.accountName());
        line.setAccountCategory(row.accountCategory());
        line.setStandardMappingCode(row.standardMappingCode());
        line.setContra(row.isContra());
        line.setActive(row.active());
        line.setNetAmount(scale(net));
        return line;
    }

    private UUID resolvePropertyAccountId(UUID propertyId, String accountCode) {
        String sql = """
                SELECT id
                FROM finance_accounts
                WHERE property_id = :propertyId
                  AND account_code = :accountCode
                """;
        List<UUID> ids = namedJdbcTemplate.query(
                sql,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("accountCode", accountCode),
                (rs, rowNum) -> rs.getObject("id", UUID.class)
        );
        if (ids.isEmpty()) {
            throw new BusinessValidationException(
                    "Unknown accountCode '" + accountCode + "' for property: " + propertyId
            );
        }
        return ids.get(0);
    }

    private long countMatchingJournalEntries(
            UUID propertyId,
            LocalDate from,
            LocalDate to,
            UUID filterAccountId
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT COUNT(*)
                FROM finance_journal_entries je
                WHERE je.property_id = :propertyId
                  AND je.status IN ('POSTED', 'REVERSED')
                  AND je.accounting_date BETWEEN :fromDate AND :toDate
                """);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("propertyId", propertyId)
                .addValue("fromDate", Date.valueOf(from))
                .addValue("toDate", Date.valueOf(to));

        if (filterAccountId != null) {
            sql.append("""
                      AND EXISTS (
                          SELECT 1
                          FROM finance_journal_lines jl
                          WHERE jl.property_id = je.property_id
                            AND jl.journal_entry_id = je.id
                            AND jl.account_id = :filterAccountId
                      )
                    """);
            params.addValue("filterAccountId", filterAccountId);
        }

        Long count = namedJdbcTemplate.queryForObject(sql.toString(), params, Long.class);
        return count == null ? 0L : count;
    }

    private List<FinanceJournalEntriesResponse.JournalEntryItem> queryPaginatedJournalEntries(
            UUID propertyId,
            LocalDate from,
            LocalDate to,
            UUID filterAccountId,
            int limit,
            long offset
    ) {
        StringBuilder sql = new StringBuilder("""
                SELECT
                    je.id,
                    je.entry_number,
                    je.accounting_date,
                    je.transaction_date,
                    je.entry_type,
                    je.status,
                    je.currency,
                    je.description,
                    je.reference,
                    je.source_type,
                    je.source_id,
                    je.total_amount,
                    je.reversal_of_entry_id,
                    je.reversed_by_entry_id
                FROM finance_journal_entries je
                WHERE je.property_id = :propertyId
                  AND je.status IN ('POSTED', 'REVERSED')
                  AND je.accounting_date BETWEEN :fromDate AND :toDate
                """);
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("propertyId", propertyId)
                .addValue("fromDate", Date.valueOf(from))
                .addValue("toDate", Date.valueOf(to))
                .addValue("limit", limit)
                .addValue("offset", offset);

        if (filterAccountId != null) {
            sql.append("""
                      AND EXISTS (
                          SELECT 1
                          FROM finance_journal_lines jl
                          WHERE jl.property_id = je.property_id
                            AND jl.journal_entry_id = je.id
                            AND jl.account_id = :filterAccountId
                      )
                    """);
            params.addValue("filterAccountId", filterAccountId);
        }

        sql.append("""
                ORDER BY je.accounting_date DESC, je.entry_number DESC, je.id DESC
                LIMIT :limit OFFSET :offset
                """);

        return namedJdbcTemplate.query(sql.toString(), params, (rs, rowNum) -> {
            FinanceJournalEntriesResponse.JournalEntryItem item = new FinanceJournalEntriesResponse.JournalEntryItem();
            item.setId(rs.getObject("id", UUID.class));
            item.setEntryNumber(rs.getString("entry_number"));
            item.setAccountingDate(rs.getDate("accounting_date").toLocalDate());
            item.setTransactionDate(rs.getDate("transaction_date").toLocalDate());
            item.setEntryType(rs.getString("entry_type"));
            item.setStatus(rs.getString("status"));
            item.setCurrency(rs.getString("currency"));
            item.setDescription(rs.getString("description"));
            item.setReference(rs.getString("reference"));
            item.setSourceType(rs.getString("source_type"));
            item.setSourceId(rs.getObject("source_id", UUID.class));
            item.setTotalAmount(requireMonetary(rs.getBigDecimal("total_amount"), "finance_journal_entries.total_amount"));
            item.setReversalOfEntryId(rs.getObject("reversal_of_entry_id", UUID.class));
            item.setReversedByEntryId(rs.getObject("reversed_by_entry_id", UUID.class));
            item.setLines(new ArrayList<>());
            return item;
        });
    }

    private void attachJournalLines(UUID propertyId, List<FinanceJournalEntriesResponse.JournalEntryItem> entries) {
        Map<UUID, FinanceJournalEntriesResponse.JournalEntryItem> byEntryId = new LinkedHashMap<>();
        List<UUID> entryIds = new ArrayList<>(entries.size());
        for (FinanceJournalEntriesResponse.JournalEntryItem entry : entries) {
            byEntryId.put(entry.getId(), entry);
            entryIds.add(entry.getId());
        }

        String sql = """
                SELECT
                    jl.id,
                    jl.journal_entry_id,
                    jl.line_number,
                    jl.account_id,
                    a.account_code,
                    a.account_name,
                    a.account_type,
                    jl.debit_amount,
                    jl.credit_amount,
                    jl.description,
                    jl.reservation_id,
                    jl.guest_id,
                    jl.entity_type,
                    jl.entity_id
                FROM finance_journal_lines jl
                JOIN finance_accounts a
                  ON a.property_id = jl.property_id
                 AND a.id = jl.account_id
                WHERE jl.property_id = :propertyId
                  AND jl.journal_entry_id IN (:entryIds)
                ORDER BY jl.journal_entry_id, jl.line_number ASC
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("propertyId", propertyId)
                .addValue("entryIds", entryIds);

        namedJdbcTemplate.query(sql, params, rs -> {
            UUID entryId = rs.getObject("journal_entry_id", UUID.class);
            FinanceJournalEntriesResponse.JournalEntryItem parent = byEntryId.get(entryId);
            if (parent == null) {
                return;
            }
            FinanceJournalEntriesResponse.JournalLineItem line = new FinanceJournalEntriesResponse.JournalLineItem();
            line.setId(rs.getObject("id", UUID.class));
            line.setLineNumber(rs.getInt("line_number"));
            line.setAccountId(rs.getObject("account_id", UUID.class));
            line.setAccountCode(rs.getString("account_code"));
            line.setAccountName(rs.getString("account_name"));
            line.setAccountType(rs.getString("account_type"));
            line.setDebitAmount(requireMonetary(rs.getBigDecimal("debit_amount"), "finance_journal_lines.debit_amount"));
            line.setCreditAmount(requireMonetary(rs.getBigDecimal("credit_amount"), "finance_journal_lines.credit_amount"));
            line.setDescription(rs.getString("description"));
            line.setReservationId(rs.getObject("reservation_id", UUID.class));
            line.setGuestId(rs.getObject("guest_id", UUID.class));
            line.setEntityType(rs.getString("entity_type"));
            line.setEntityId(rs.getObject("entity_id", UUID.class));
            parent.getLines().add(line);
        });
    }

    private MappedAccount resolveRequiredMappedAccount(UUID propertyId, String mappingCode) {
        String sql = """
                SELECT id, account_code, account_name, standard_mapping_code
                FROM finance_accounts
                WHERE property_id = :propertyId
                  AND standard_mapping_code = :mappingCode
                """;
        List<MappedAccount> rows = namedJdbcTemplate.query(
                sql,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("mappingCode", mappingCode),
                (rs, rowNum) -> new MappedAccount(
                        rs.getObject("id", UUID.class),
                        rs.getString("account_code"),
                        rs.getString("account_name"),
                        rs.getString("standard_mapping_code")
                )
        );
        if (rows.isEmpty()) {
            throw new BusinessValidationException(
                    "Required finance account mapping '" + mappingCode + "' is missing for property: " + propertyId
            );
        }
        if (rows.size() > 1) {
            throw new BusinessValidationException(
                    "Ambiguous finance account mapping '" + mappingCode + "' (" + rows.size() + " accounts) for property: " + propertyId
            );
        }
        return rows.get(0);
    }

    private AccountBookSummaryRow queryAccountBookSummary(
            UUID propertyId,
            UUID accountId,
            LocalDate from,
            LocalDate to
    ) {
        String sql = """
                SELECT
                    COALESCE(SUM(CASE WHEN je.accounting_date < :fromDate THEN jl.debit_amount - jl.credit_amount ELSE 0 END), 0) AS opening_balance,
                    COALESCE(SUM(CASE WHEN je.accounting_date BETWEEN :fromDate AND :toDate THEN jl.debit_amount ELSE 0 END), 0) AS period_debit_total,
                    COALESCE(SUM(CASE WHEN je.accounting_date BETWEEN :fromDate AND :toDate THEN jl.credit_amount ELSE 0 END), 0) AS period_credit_total,
                    COUNT(*) FILTER (WHERE je.accounting_date BETWEEN :fromDate AND :toDate) AS period_line_count
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je
                  ON je.property_id = jl.property_id
                 AND je.id = jl.journal_entry_id
                WHERE jl.property_id = :propertyId
                  AND jl.account_id = :accountId
                  AND je.status IN ('POSTED', 'REVERSED')
                  AND je.accounting_date <= :toDate
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("propertyId", propertyId)
                .addValue("accountId", accountId)
                .addValue("fromDate", Date.valueOf(from))
                .addValue("toDate", Date.valueOf(to));

        return namedJdbcTemplate.queryForObject(sql, params, (rs, rowNum) -> new AccountBookSummaryRow(
                rs.getBigDecimal("opening_balance"),
                rs.getBigDecimal("period_debit_total"),
                rs.getBigDecimal("period_credit_total"),
                rs.getLong("period_line_count")
        ));
    }

    private List<FinanceAccountBookResponse.MovementItem> queryAccountBookMovements(
            UUID propertyId,
            UUID accountId,
            LocalDate from,
            LocalDate to,
            BigDecimal openingBalance,
            int limit,
            long offset
    ) {
        String sql = """
                WITH period_movements AS (
                    SELECT
                        je.id AS journal_entry_id,
                        jl.id AS journal_line_id,
                        je.entry_number,
                        je.accounting_date,
                        je.transaction_date,
                        jl.line_number,
                        je.entry_type,
                        je.status AS entry_status,
                        jl.debit_amount,
                        jl.credit_amount,
                        (jl.debit_amount - jl.credit_amount) AS signed_movement,
                        (:openingBalance + SUM(jl.debit_amount - jl.credit_amount) OVER (
                            ORDER BY je.accounting_date ASC, je.entry_number ASC, je.id ASC, jl.line_number ASC, jl.id ASC
                            ROWS BETWEEN UNBOUNDED PRECEDING AND CURRENT ROW
                        )) AS running_balance,
                        je.description AS journal_description,
                        jl.description AS line_description,
                        je.reference,
                        je.source_type,
                        je.source_id,
                        je.reversal_of_entry_id,
                        je.reversed_by_entry_id,
                        jl.reservation_id,
                        jl.guest_id
                    FROM finance_journal_lines jl
                    JOIN finance_journal_entries je
                      ON je.property_id = jl.property_id
                     AND je.id = jl.journal_entry_id
                    WHERE jl.property_id = :propertyId
                      AND jl.account_id = :accountId
                      AND je.status IN ('POSTED', 'REVERSED')
                      AND je.accounting_date BETWEEN :fromDate AND :toDate
                )
                SELECT *
                FROM period_movements
                ORDER BY accounting_date ASC, entry_number ASC, journal_entry_id ASC, line_number ASC, journal_line_id ASC
                LIMIT :limit OFFSET :offset
                """;
        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("propertyId", propertyId)
                .addValue("accountId", accountId)
                .addValue("fromDate", Date.valueOf(from))
                .addValue("toDate", Date.valueOf(to))
                .addValue("openingBalance", openingBalance)
                .addValue("limit", limit)
                .addValue("offset", offset);

        return namedJdbcTemplate.query(sql, params, (rs, rowNum) -> {
            FinanceAccountBookResponse.MovementItem item = new FinanceAccountBookResponse.MovementItem();
            item.setJournalEntryId(rs.getObject("journal_entry_id", UUID.class));
            item.setJournalLineId(rs.getObject("journal_line_id", UUID.class));
            item.setEntryNumber(rs.getString("entry_number"));
            item.setAccountingDate(rs.getDate("accounting_date").toLocalDate());
            item.setTransactionDate(rs.getDate("transaction_date").toLocalDate());
            item.setLineNumber(rs.getInt("line_number"));
            item.setEntryType(rs.getString("entry_type"));
            item.setEntryStatus(rs.getString("entry_status"));
            item.setDebitAmount(requireMonetary(rs.getBigDecimal("debit_amount"), "finance_journal_lines.debit_amount"));
            item.setCreditAmount(requireMonetary(rs.getBigDecimal("credit_amount"), "finance_journal_lines.credit_amount"));
            item.setSignedMovement(requireMonetary(rs.getBigDecimal("signed_movement"), "signed_movement"));
            item.setRunningBalance(requireMonetary(rs.getBigDecimal("running_balance"), "running_balance"));
            item.setJournalDescription(rs.getString("journal_description"));
            item.setLineDescription(rs.getString("line_description"));
            item.setReference(rs.getString("reference"));
            item.setSourceType(rs.getString("source_type"));
            item.setSourceId(rs.getObject("source_id", UUID.class));
            item.setReversalOfEntryId(rs.getObject("reversal_of_entry_id", UUID.class));
            item.setReversedByEntryId(rs.getObject("reversed_by_entry_id", UUID.class));
            item.setReservationId(rs.getObject("reservation_id", UUID.class));
            item.setGuestId(rs.getObject("guest_id", UUID.class));
            return item;
        });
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
                    a.account_name,
                    a.account_type,
                    a.account_category,
                    a.is_contra,
                    a.is_active,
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
                GROUP BY a.id, a.account_code, a.account_name, a.account_type, a.account_category, a.is_contra, a.is_active, a.standard_mapping_code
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
                rs.getString("account_name"),
                rs.getString("account_type"),
                rs.getString("account_category"),
                rs.getBoolean("is_contra"),
                rs.getBoolean("is_active"),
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
                       )))) AS ar_collections,
                    (SELECT COALESCE(SUM(p.amount), 0)
                     FROM guest_advance_refund_disbursements p
                     JOIN finance_journal_entries je
                       ON je.property_id = p.property_id AND je.id = p.journal_entry_id
                     WHERE p.property_id = :propertyId
                       AND p.status = 'POSTED'
                       AND je.accounting_date <= :asOfDate
                       AND (je.status = 'POSTED' OR (je.status = 'REVERSED' AND NOT EXISTS (
                           SELECT 1 FROM finance_journal_entries rev
                           WHERE rev.property_id = je.property_id
                             AND rev.id = je.reversed_by_entry_id
                             AND rev.accounting_date <= :asOfDate
                       )))) AS posted_advance_refunds
                """;

        MapSqlParameterSource params = new MapSqlParameterSource()
                .addValue("propertyId", propertyId)
                .addValue("asOfDate", Date.valueOf(asOf));

        return namedJdbcTemplate.queryForObject(sql, params, (rs, rowNum) -> {
            BigDecimal advances = rs.getBigDecimal("advance_receipts");
            BigDecimal earned = rs.getBigDecimal("earned_charges");
            BigDecimal applied = rs.getBigDecimal("deposit_applications");
            BigDecimal collected = rs.getBigDecimal("ar_collections");
            BigDecimal paidAdvanceRefunds = rs.getBigDecimal("posted_advance_refunds");
            BigDecimal subledgerAr = earned.subtract(applied).subtract(collected);
            // Verified refunds reduce the original guest advance liability:
            // Dr 2100 / Cr cash-bank. Review approval alone never reduces it.
            BigDecimal subledgerUnapplied = advances.subtract(applied).subtract(paidAdvanceRefunds);
            return new SubledgerTotals(subledgerAr, subledgerUnapplied);
        });
    }

    private static BigDecimal zero() {
        return BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal scale(BigDecimal value) {
        return (value == null ? BigDecimal.ZERO : value).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal requireMonetary(BigDecimal value, String fieldName) {
        if (value == null) {
            throw new IllegalStateException("Unexpected null monetary value in ledger column: " + fieldName);
        }
        return value.setScale(2, RoundingMode.HALF_UP);
    }

    private record DateRange(
            LocalDate from,
            LocalDate to
    ) {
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
            String accountName,
            String accountType,
            String accountCategory,
            boolean isContra,
            boolean active,
            String standardMappingCode,
            BigDecimal periodDebit,
            BigDecimal periodCredit,
            BigDecimal asOfDebit,
            BigDecimal asOfCredit
    ) {
        boolean hasPeriodActivity() {
            return periodDebit.compareTo(BigDecimal.ZERO) != 0
                    || periodCredit.compareTo(BigDecimal.ZERO) != 0;
        }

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

    private record MappedAccount(
            UUID accountId,
            String accountCode,
            String accountName,
            String standardMappingCode
    ) {
    }

    private record AccountBookSummaryRow(
            BigDecimal openingBalance,
            BigDecimal periodDebitTotal,
            BigDecimal periodCreditTotal,
            long periodLineCount
    ) {
    }
}
