package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetDepreciationCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetLocationUpdateRequest;
import com.homestay.pms_backend.dto.request.PropertyAssetPolicyCreateRequest;
import com.homestay.pms_backend.dto.request.PropertyDepreciationPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetDepreciationEntryResponse;
import com.homestay.pms_backend.dto.response.FixedAssetFinancialSummaryResponse;
import com.homestay.pms_backend.dto.response.FixedAssetResponse;
import com.homestay.pms_backend.dto.response.PropertyDepreciationPolicyResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.AssetCapitalizationStatus;
import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.AssetTaxBasisStatus;
import com.homestay.pms_backend.enums.DepreciationPolicyStatus;
import com.homestay.pms_backend.enums.FixedAssetAcquisitionMethod;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import com.homestay.pms_backend.enums.FixedAssetOperationalStatus;
import com.homestay.pms_backend.enums.IdleAssetDepreciationTreatment;
import com.homestay.pms_backend.enums.PartialMonthConvention;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.service.FixedAssetDepreciationService;
import com.homestay.pms_backend.service.FixedAssetService;
import com.homestay.pms_backend.test.IsolatedDatabaseTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@IsolatedDatabaseTest
@DisplayName("Step 3.4.3.13B.11B: V23 Fixed Asset Depreciation Integration Tests")
class FixedAssetDepreciationIntegrationTest {

    @Autowired
    private FixedAssetService fixedAssetService;

    @Autowired
    private FixedAssetDepreciationService depreciationService;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private JdbcTemplate appJdbcTemplate;

    @Autowired
    private Environment environment;

    private final List<UUID> createdPropertyIds = new ArrayList<>();
    private Property propertyA;
    private Property propertyB;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        propertyA = createProperty("La Vivante Depr " + suffix, "LD" + suffix);
        propertyB = createProperty("El Hogar Depr " + suffix, "ED" + suffix);

        initializePropertyFinances(propertyA.getId(), today.minusMonths(6).withDayOfMonth(1));
        initializePropertyFinances(propertyB.getId(), today.minusMonths(6).withDayOfMonth(1));
        ensureOpenMonthlyPeriods(propertyA.getId(), 7);
        ensureOpenMonthlyPeriods(propertyB.getId(), 7);

        setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (createdPropertyIds.isEmpty()) {
            return;
        }
        JdbcTemplate admin = createAdminJdbcTemplate();
        admin.execute("ALTER TABLE fixed_asset_depreciation_entries DISABLE TRIGGER trg_enforce_fixed_asset_depreciation_integrity;");
        admin.execute("ALTER TABLE property_depreciation_policies DISABLE TRIGGER trg_enforce_property_depreciation_policy_immutability;");
        admin.execute("ALTER TABLE fixed_assets DISABLE TRIGGER trg_enforce_fixed_asset_integrity;");
        admin.execute("ALTER TABLE property_asset_policies DISABLE TRIGGER trg_enforce_property_asset_policy_immutability;");
        admin.execute("ALTER TABLE finance_journal_lines DISABLE TRIGGER trg_finance_journal_lines_parent_lock;");
        admin.execute("ALTER TABLE finance_journal_entries DISABLE TRIGGER trg_finance_journal_entries_immutable;");
        admin.execute("ALTER TABLE finance_audit_events DISABLE TRIGGER trg_finance_audit_events_immutable;");
        admin.execute("ALTER TABLE finance_accounting_periods DISABLE TRIGGER trg_finance_accounting_periods_immutable;");
        admin.execute("ALTER TABLE property_financial_settings DISABLE TRIGGER trg_property_financial_settings_immutability;");

        try {
            for (UUID propId : createdPropertyIds) {
                admin.update("DELETE FROM fixed_asset_depreciation_entries WHERE property_id = ?", propId);
                admin.update("DELETE FROM property_depreciation_policies WHERE property_id = ?", propId);
                admin.update("DELETE FROM fixed_assets WHERE property_id = ?", propId);
                admin.update("DELETE FROM property_asset_policies WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_journal_lines WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_journal_entries WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_audit_events WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_accounting_periods WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_accounts WHERE property_id = ?", propId);
                admin.update("DELETE FROM property_financial_settings WHERE property_id = ?", propId);
                admin.update("DELETE FROM api_idempotency_keys WHERE property_id = ?", propId);
                admin.update("DELETE FROM properties WHERE id = ?", propId);
            }
        } finally {
            admin.execute("ALTER TABLE fixed_asset_depreciation_entries ENABLE TRIGGER trg_enforce_fixed_asset_depreciation_integrity;");
            admin.execute("ALTER TABLE property_depreciation_policies ENABLE TRIGGER trg_enforce_property_depreciation_policy_immutability;");
            admin.execute("ALTER TABLE fixed_assets ENABLE TRIGGER trg_enforce_fixed_asset_integrity;");
            admin.execute("ALTER TABLE property_asset_policies ENABLE TRIGGER trg_enforce_property_asset_policy_immutability;");
            admin.execute("ALTER TABLE finance_journal_lines ENABLE TRIGGER trg_finance_journal_lines_parent_lock;");
            admin.execute("ALTER TABLE finance_journal_entries ENABLE TRIGGER trg_finance_journal_entries_immutable;");
            admin.execute("ALTER TABLE finance_audit_events ENABLE TRIGGER trg_finance_audit_events_immutable;");
            admin.execute("ALTER TABLE finance_accounting_periods ENABLE TRIGGER trg_finance_accounting_periods_immutable;");
            admin.execute("ALTER TABLE property_financial_settings ENABLE TRIGGER trg_property_financial_settings_immutability;");
            createdPropertyIds.clear();
        }
    }

    @Test
    @DisplayName("A & B & C & D. Policy approval, unverified rejected, wrong-property rejected, WDV rejected")
    void testABCD_PolicyGatesAndWdvRejected() {
        approveAssetPolicy(propertyA.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 3);
        LocalDate m3 = today.minusMonths(3).withDayOfMonth(1);
        FixedAssetResponse asset = registerCashAsset(propertyA.getId(), "Laptop", "30000.00", "0.00", m3);

        // B. No policy -> rejected
        FixedAssetDepreciationCreateRequest req = deprReq(m3);
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(propertyA.getId(), asset.getId(), "KEY-NOPOL", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("no approved depreciation policy");

        // B. UNVERIFIED policy -> rejected
        PropertyDepreciationPolicyResponse unverified = depreciationService.approveDepreciationPolicy(
                propertyA.getId(), "KEY-DP-UNVER",
                buildDeprPolicyReq(DepreciationPolicyStatus.UNVERIFIED, PartialMonthConvention.PRO_RATA_ACTUAL_DAYS, m3)
        );
        assertThat(unverified.getPolicyVersion()).isEqualTo(1);
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(propertyA.getId(), asset.getId(), "KEY-UNVER", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("UNVERIFIED");

        // A & C. Approved policy on propertyA does not apply to propertyB; wrong-property asset rejected
        depreciationService.approveDepreciationPolicy(
                propertyA.getId(), "KEY-DP-APP",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.PRO_RATA_ACTUAL_DAYS, m3)
        );
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(propertyB.getId(), asset.getId(), "KEY-XPROP", req))
                .isInstanceOf(ResourceNotFoundException.class);

        // D. Unsupported WDV rejected
        approveAssetPolicy(propertyB.getId(), AssetDepreciationMethod.WDV, 12);
        depreciationService.approveDepreciationPolicy(
                propertyB.getId(), "KEY-DP-B",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.FULL_MONTH_IN_SERVICE, m3)
        );
        FixedAssetResponse wdvAsset = registerCashAsset(propertyB.getId(), "WDV AC", "40000.00", "0.00", m3);
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(propertyB.getId(), wdvAsset.getId(), "KEY-WDV", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Only STRAIGHT_LINE");
    }

    @Test
    @DisplayName("E & F & I & J & K & L & S & T & U & AF & AG. Pro-rata partial month, rounding, final remainder, salvage floor, journals, and GL reconciliation")
    void testEF_ProRataScheduleRoundingAndSummary() {
        // 3-month useful life, cost 10000.00, salvage 1000.00 -> depreciable 9000.00, base = 3000.00/mo
        // Placed in service mid-month (day 15 of month m4 = 4 months ago)
        LocalDate m4 = today.minusMonths(4).withDayOfMonth(1);
        LocalDate inServiceMid = m4.withDayOfMonth(15);
        approveAssetPolicy(propertyA.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 3);
        depreciationService.approveDepreciationPolicy(
                propertyA.getId(), "KEY-PR-POL",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.PRO_RATA_ACTUAL_DAYS, m4)
        );

        FixedAssetResponse asset = registerCashAsset(propertyA.getId(), "ProRata Bed", "10000.00", "1000.00", inServiceMid);

        // Month 1 (partial: daysInMonth - 14)
        FixedAssetDepreciationEntryResponse e1 = depreciationService.postMonthlyDepreciation(
                propertyA.getId(), asset.getId(), "KEY-PR-1", deprReq(m4));
        assertJournalLines(e1.getJournalEntryId(), "5400", "1590", e1.getDepreciationAmount());

        // Month 2 (full 3000.00)
        FixedAssetDepreciationEntryResponse e2 = depreciationService.postMonthlyDepreciation(
                propertyA.getId(), asset.getId(), "KEY-PR-2", deprReq(m4.plusMonths(1)));
        assertThat(e2.getDepreciationAmount()).isEqualByComparingTo("3000.00");

        // Month 3 (full 3000.00)
        FixedAssetDepreciationEntryResponse e3 = depreciationService.postMonthlyDepreciation(
                propertyA.getId(), asset.getId(), "KEY-PR-3", deprReq(m4.plusMonths(2)));
        assertThat(e3.getDepreciationAmount()).isEqualByComparingTo("3000.00");

        // Month 4 (additional final partial month absorbing exact remainder -> NBV = salvage 1000.00)
        FixedAssetDepreciationEntryResponse e4 = depreciationService.postMonthlyDepreciation(
                propertyA.getId(), asset.getId(), "KEY-PR-4", deprReq(m4.plusMonths(3)));
        assertThat(e4.getCumulativeDepreciation()).isEqualByComparingTo("9000.00");
        assertThat(e4.getRemainingNetBookValue()).isEqualByComparingTo("1000.00");

        // Month 5 (beyond schedule / fully depreciated -> rejected)
        if (!today.minusMonths(1).withDayOfMonth(1).isBefore(m4.plusMonths(4))) {
            assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                    propertyA.getId(), asset.getId(), "KEY-PR-5", deprReq(m4.plusMonths(4))))
                    .isInstanceOf(BusinessValidationException.class);
        }

        FixedAssetFinancialSummaryResponse summary = depreciationService.getAssetFinancialSummary(propertyA.getId(), asset.getId());
        assertThat(summary.getTotalPostedDepreciation()).isEqualByComparingTo("9000.00");
        assertThat(summary.getCurrentNetBookValue()).isEqualByComparingTo("1000.00");
        assertThat(summary.getRemainingDepreciableAmount()).isEqualByComparingTo("0.00");
        assertThat(summary.isDepreciationComplete()).isTrue();
        assertThat(summary.isSubledgerGlReconciled()).isTrue();
        assertThat(summary.getGlAccumulatedDepreciation1590()).isEqualByComparingTo("9000.00");
        assertThat(summary.getGlDepreciationExpense5400()).isEqualByComparingTo("9000.00");
    }

    @Test
    @DisplayName("G & H & M & N & O & P & Q & R. Conventions, completed-month, pre-in-service, closed/locked period, and duplicate month")
    void testGHMNOPQR_ConventionsAndPeriodSafeguards() {
        LocalDate m3 = today.minusMonths(3).withDayOfMonth(1);
        LocalDate midM3 = m3.withDayOfMonth(15);

        // G. NEXT_FULL_MONTH on propertyA
        approveAssetPolicy(propertyA.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 3);
        depreciationService.approveDepreciationPolicy(
                propertyA.getId(), "KEY-NFM-POL",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.NEXT_FULL_MONTH, m3)
        );
        FixedAssetResponse assetA = registerCashAsset(propertyA.getId(), "NFM Fridge", "9000.00", "0.00", midM3);

        // O. Pre-eligible month (m3) rejected for NEXT_FULL_MONTH
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                propertyA.getId(), assetA.getId(), "KEY-PRE", deprReq(m3)))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("first eligible");

        // M & N. Future month and incomplete current month rejected
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                propertyA.getId(), assetA.getId(), "KEY-CURR", deprReq(today.withDayOfMonth(1))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("completed calendar months");

        // First eligible month (m3 + 1) succeeds with full 3000.00
        FixedAssetDepreciationEntryResponse firstNfm = depreciationService.postMonthlyDepreciation(
                propertyA.getId(), assetA.getId(), "KEY-NFM-1", deprReq(m3.plusMonths(1)));
        assertThat(firstNfm.getDepreciationAmount()).isEqualByComparingTo("3000.00");

        // R. Duplicate month with different key rejected
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                propertyA.getId(), assetA.getId(), "KEY-NFM-DUP", deprReq(m3.plusMonths(1))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("already posted");

        // H. FULL_MONTH_IN_SERVICE on propertyB
        approveAssetPolicy(propertyB.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 3);
        depreciationService.approveDepreciationPolicy(
                propertyB.getId(), "KEY-FMS-POL",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.FULL_MONTH_IN_SERVICE, m3)
        );
        FixedAssetResponse assetB = registerCashAsset(propertyB.getId(), "FMS Sofa", "9000.00", "0.00", midM3);
        FixedAssetDepreciationEntryResponse firstFms = depreciationService.postMonthlyDepreciation(
                propertyB.getId(), assetB.getId(), "KEY-FMS-1", deprReq(m3));
        assertThat(firstFms.getDepreciationAmount()).isEqualByComparingTo("3000.00");

        // Q. Locked date rejected
        LocalDate m2End = m3.plusMonths(1).withDayOfMonth(m3.plusMonths(1).lengthOfMonth());
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?",
                Date.valueOf(m2End), propertyB.getId()
        );
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                propertyB.getId(), assetB.getId(), "KEY-LOCK", deprReq(m3.plusMonths(1))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("locked accounting period");

        // P. Closed period rejected
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = NULL WHERE property_id = ?",
                propertyB.getId()
        );
        // Close periods in chronological order: the database intentionally rejects
        // bulk closing when an earlier accounting period is still OPEN.
        // Include the month under test so its depreciation posting is blocked.
        JdbcTemplate admin = createAdminJdbcTemplate();
        List<UUID> periodIds = admin.queryForList(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' "
                        + "AND start_date <= ? ORDER BY start_date ASC",
                UUID.class, propertyB.getId(), Date.valueOf(m3.plusMonths(1))
        );
        assertThat(periodIds).isNotEmpty();
        for (UUID periodId : periodIds) {
            assertThat(admin.update(
                    "UPDATE finance_accounting_periods SET status = 'CLOSED', "
                            + "closed_at = CURRENT_TIMESTAMP, closed_by = 'admin' WHERE id = ?",
                    periodId
            )).isEqualTo(1);
        }
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                propertyB.getId(), assetB.getId(), "KEY-CLOSED", deprReq(m3.plusMonths(1))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No OPEN accounting period");
    }

    @Test
    @DisplayName("V & W & Y & AA & AB & AC & AD & AE. Direct SQL guards, 6-way concurrency, idempotency, rollback, and immutability")
    void testVW_ConcurrencyIdempotencyRollbackAndSqlGuards() throws Exception {
        LocalDate m3 = today.minusMonths(3).withDayOfMonth(1);
        approveAssetPolicy(propertyA.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 3);
        PropertyDepreciationPolicyResponse deprPol = depreciationService.approveDepreciationPolicy(
                propertyA.getId(), "KEY-DP-CONC",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.FULL_MONTH_IN_SERVICE, m3)
        );
        FixedAssetResponse asset = registerCashAsset(propertyA.getId(), "Conc AC", "9000.00", "0.00", m3);

        // Y. 6-way concurrent identical request -> 1 entry
        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<FixedAssetDepreciationEntryResponse> ok = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> err = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
                    ok.add(depreciationService.postMonthlyDepreciation(propertyA.getId(), asset.getId(), "KEY-CONC-D", deprReq(m3)));
                } catch (Throwable t) {
                    err.add(t);
                } finally {
                    done.countDown();
                }
            });
        }
        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        done.await(15, TimeUnit.SECONDS);
        executor.shutdownNow();

        Integer count = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fixed_asset_depreciation_entries WHERE fixed_asset_id = ? AND depreciation_month = ?",
                Integer.class, asset.getId(), Date.valueOf(m3)
        );
        assertThat(count).isEqualTo(1);
        assertThat(ok.size() + err.size()).isEqualTo(threads);

        // AA & AB & AC. Idempotent replay, conflict, and replay after HTTP cleanup
        IdempotentResult<FixedAssetDepreciationEntryResponse> replay =
                depreciationService.postMonthlyDepreciationIdempotent(propertyA.getId(), asset.getId(), "KEY-CONC-D", deprReq(m3));
        assertThat(replay.replayed()).isTrue();

        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciationIdempotent(
                propertyA.getId(), asset.getId(), "KEY-CONC-D", deprReq(m3.plusMonths(1))))
                .isInstanceOf(IdempotencyConflictException.class);

        createAdminJdbcTemplate().update("DELETE FROM api_idempotency_keys WHERE idempotency_key = 'KEY-CONC-D'");
        IdempotentResult<FixedAssetDepreciationEntryResponse> afterPurge =
                depreciationService.postMonthlyDepreciationIdempotent(propertyA.getId(), asset.getId(), "KEY-CONC-D", deprReq(m3));
        assertThat(afterPurge.replayed()).isTrue();

        // AE. Immutability
        JdbcTemplate admin = createAdminJdbcTemplate();
        assertThatThrownBy(() -> admin.update(
                "UPDATE fixed_asset_depreciation_entries SET depreciation_amount = 1.00 WHERE id = ?", replay.data().getId()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> admin.update(
                "DELETE FROM fixed_asset_depreciation_entries WHERE id = ?", replay.data().getId()))
                .isInstanceOf(DataAccessException.class);

        // V & W. Direct SQL inflated amount & wrong journal rejected
        LocalDate m2 = m3.plusMonths(1);
        LocalDate m2End = m2.withDayOfMonth(m2.lengthOfMonth());
        UUID expAcct = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '5400'", UUID.class, propertyA.getId());
        UUID accumAcct = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1590'", UUID.class, propertyA.getId());
        UUID periodId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' AND ? BETWEEN start_date AND end_date LIMIT 1",
                UUID.class, propertyA.getId(), Date.valueOf(m2End));

        UUID badEntryId = UUID.randomUUID();
        UUID badJournalId = UUID.randomUUID();
        assertThatThrownBy(() -> {
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_entries (
                        id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date,
                        entry_type, source_type, source_id, description, currency, total_amount, status, created_by
                    ) VALUES (?, ?, 'JRN-INF-DEP', ?, ?, ?, 'STANDARD', 'FIXED_ASSET_DEPRECIATION', ?, 'Inflated', 'INR', 0.00, 'DRAFT', 'test')
                    """, badJournalId, propertyA.getId(), periodId, Date.valueOf(m2End), Date.valueOf(m2End), badEntryId);
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount)
                    VALUES (?, ?, ?, 1, ?, 5000.00, 0.00), (?, ?, ?, 2, ?, 0.00, 5000.00)
                    """, UUID.randomUUID(), propertyA.getId(), badJournalId, expAcct,
                    UUID.randomUUID(), propertyA.getId(), badJournalId, accumAcct);
            appJdbcTemplate.execute("SELECT fn_post_journal_entry('" + badJournalId + "'::UUID, 'test')");
            appJdbcTemplate.update("""
                    INSERT INTO fixed_asset_depreciation_entries (
                        id, property_id, fixed_asset_id, depreciation_month, accounting_date, accounting_period_id,
                        depreciation_amount, cumulative_depreciation, remaining_net_book_value, currency, depreciation_method,
                        depreciation_policy_id, depreciation_policy_version, asset_policy_id, asset_policy_version,
                        expense_account_id, accum_depr_account_id, journal_entry_id, status, posted_at, created_by,
                        idempotency_key, request_fingerprint
                    ) VALUES (
                        ?, ?, ?, ?, ?, ?, 5000.00, 8000.00, 1000.00, 'INR', 'STRAIGHT_LINE',
                        ?, ?, ?, ?, ?, ?, ?, 'POSTED', CURRENT_TIMESTAMP, 'test', 'KEY-BAD-INF', 'FP-BAD'
                    )
                    """, badEntryId, propertyA.getId(), asset.getId(), Date.valueOf(m2), Date.valueOf(m2End), periodId,
                    deprPol.getId(), deprPol.getPolicyVersion(), asset.getPolicyId(), asset.getPolicyVersion(),
                    expAcct, accumAcct, badJournalId);
        }).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("Expected depreciation_amount");

        // AD. Atomic rollback when 5400 disabled
        admin.update("UPDATE finance_accounts SET is_active = FALSE WHERE property_id = ? AND account_code = '5400'", propertyA.getId());
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                propertyA.getId(), asset.getId(), "KEY-RB-DEP", deprReq(m2)))
                .isInstanceOf(BusinessValidationException.class);
        Integer m2Count = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fixed_asset_depreciation_entries WHERE fixed_asset_id = ? AND depreciation_month = ?",
                Integer.class, asset.getId(), Date.valueOf(m2)
        );
        assertThat(m2Count).isZero();
    }

    @Test
    @DisplayName("AI. Calendar edge cases (Jan 31, Feb 28, Feb 29 leap, Dec->Jan rollover, 1-month life, cent rounding, IDLE asset)")
    void testAI_CalendarEdgeCasesAndCentRounding() {
        // 1. Cent rounding: 1000.00 over 3 months -> 333.33, 333.33, 333.34 + Dec->Jan rollover (2025-12 -> 2026-01 -> 2026-02)
        LocalDate dec2025 = LocalDate.of(2025, 12, 1);
        LocalDate jan2026 = LocalDate.of(2026, 1, 1);
        LocalDate feb2026 = LocalDate.of(2026, 2, 1);
        ensureOpenPeriodForMonth(propertyA.getId(), dec2025);
        ensureOpenPeriodForMonth(propertyA.getId(), jan2026);
        ensureOpenPeriodForMonth(propertyA.getId(), feb2026);

        approveAssetPolicyWithEffectiveDate(propertyA.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 3, LocalDate.of(2024, 1, 1));
        depreciationService.approveDepreciationPolicy(
                propertyA.getId(), "KEY-CAL-POL",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.PRO_RATA_ACTUAL_DAYS, LocalDate.of(2024, 1, 1))
        );

        FixedAssetResponse centAsset = registerCashAsset(propertyA.getId(), "Cent Chair", "1000.00", "0.00", dec2025);
        // Mark IDLE -> CONTINUE_DEPRECIATION still depreciates
        FixedAssetLocationUpdateRequest idleReq = new FixedAssetLocationUpdateRequest();
        idleReq.setOperationalStatus(FixedAssetOperationalStatus.IDLE);
        fixedAssetService.updateFixedAssetLocation(propertyA.getId(), centAsset.getId(), idleReq);

        FixedAssetDepreciationEntryResponse c1 = depreciationService.postMonthlyDepreciation(propertyA.getId(), centAsset.getId(), "KEY-C1", deprReq(dec2025));
        FixedAssetDepreciationEntryResponse c2 = depreciationService.postMonthlyDepreciation(propertyA.getId(), centAsset.getId(), "KEY-C2", deprReq(jan2026));
        FixedAssetDepreciationEntryResponse c3 = depreciationService.postMonthlyDepreciation(propertyA.getId(), centAsset.getId(), "KEY-C3", deprReq(feb2026));
        assertThat(c1.getDepreciationAmount()).isEqualByComparingTo("333.33");
        assertThat(c2.getDepreciationAmount()).isEqualByComparingTo("333.33");
        assertThat(c3.getDepreciationAmount()).isEqualByComparingTo("333.34");
        assertThat(c3.getCumulativeDepreciation()).isEqualByComparingTo("1000.00");

        // 2. Jan 31 in-service (1/31 of baseMonthly 1000.00 = 32.26)
        LocalDate jan31 = LocalDate.of(2025, 1, 31);
        ensureOpenPeriodForMonth(propertyA.getId(), LocalDate.of(2025, 1, 1));
        FixedAssetResponse jan31Asset = registerCashAsset(propertyA.getId(), "Jan31 Desk", "3000.00", "0.00", jan31);
        FixedAssetDepreciationEntryResponse j1 = depreciationService.postMonthlyDepreciation(propertyA.getId(), jan31Asset.getId(), "KEY-J31", deprReq(LocalDate.of(2025, 1, 1)));
        assertThat(j1.getDepreciationAmount()).isEqualByComparingTo("32.26");

        // 3. Feb 28 non-leap year (1/28 of baseMonthly 1000.00 = 35.71)
        LocalDate feb28 = LocalDate.of(2025, 2, 28);
        ensureOpenPeriodForMonth(propertyA.getId(), LocalDate.of(2025, 2, 1));
        FixedAssetResponse feb28Asset = registerCashAsset(propertyA.getId(), "Feb28 Desk", "3000.00", "0.00", feb28);
        FixedAssetDepreciationEntryResponse f28 = depreciationService.postMonthlyDepreciation(propertyA.getId(), feb28Asset.getId(), "KEY-F28", deprReq(LocalDate.of(2025, 2, 1)));
        assertThat(f28.getDepreciationAmount()).isEqualByComparingTo("35.71");

        // 4. Feb 29 leap year (1/29 of baseMonthly 1000.00 = 34.48)
        LocalDate feb29 = LocalDate.of(2024, 2, 29);
        ensureOpenPeriodForMonth(propertyA.getId(), LocalDate.of(2024, 2, 1));
        FixedAssetResponse feb29Asset = registerCashAsset(propertyA.getId(), "Feb29 Desk", "3000.00", "0.00", feb29);
        FixedAssetDepreciationEntryResponse f29 = depreciationService.postMonthlyDepreciation(propertyA.getId(), feb29Asset.getId(), "KEY-F29", deprReq(LocalDate.of(2024, 2, 1)));
        assertThat(f29.getDepreciationAmount()).isEqualByComparingTo("34.48");

        // 5. Useful life of 1 month on propertyB (mid-month pro-rata -> 2 months totaling exact 1500.00)
        LocalDate mar2025 = LocalDate.of(2025, 3, 1);
        LocalDate apr2025 = LocalDate.of(2025, 4, 1);
        ensureOpenPeriodForMonth(propertyB.getId(), mar2025);
        ensureOpenPeriodForMonth(propertyB.getId(), apr2025);
        approveAssetPolicyWithEffectiveDate(propertyB.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 1, LocalDate.of(2024, 1, 1));
        depreciationService.approveDepreciationPolicy(
                propertyB.getId(), "KEY-1M-POL",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.PRO_RATA_ACTUAL_DAYS, LocalDate.of(2024, 1, 1))
        );
        FixedAssetResponse oneMonthAsset = registerCashAsset(propertyB.getId(), "1M Lamp", "1500.00", "0.00", LocalDate.of(2025, 3, 16));
        FixedAssetDepreciationEntryResponse om1 = depreciationService.postMonthlyDepreciation(propertyB.getId(), oneMonthAsset.getId(), "KEY-1M-1", deprReq(mar2025));
        FixedAssetDepreciationEntryResponse om2 = depreciationService.postMonthlyDepreciation(propertyB.getId(), oneMonthAsset.getId(), "KEY-1M-2", deprReq(apr2025));
        assertThat(om1.getDepreciationAmount().add(om2.getDepreciationAmount())).isEqualByComparingTo("1500.00");
        assertThat(om2.getRemainingNetBookValue()).isEqualByComparingTo("0.00");
    }

    @Test
    @DisplayName("AJ. Policy freeze, sequential skip rejected, direct SQL timezone/journal bypasses rejected, concurrent separate assets")
    void testAJ_PolicyFreezeSequentialSkipDirectSqlDateAndJournalBypasses() throws Exception {
        LocalDate m4 = today.minusMonths(4).withDayOfMonth(1);
        approveAssetPolicy(propertyA.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 3);
        PropertyDepreciationPolicyResponse pol1 = depreciationService.approveDepreciationPolicy(
                propertyA.getId(), "KEY-PF-1",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.PRO_RATA_ACTUAL_DAYS, m4)
        );
        FixedAssetResponse asset1 = registerCashAsset(propertyA.getId(), "Asset One", "9000.00", "0.00", m4);
        FixedAssetResponse asset2 = registerCashAsset(propertyA.getId(), "Asset Two", "6000.00", "0.00", m4);

        // Post month m4 for asset1
        depreciationService.postMonthlyDepreciation(propertyA.getId(), asset1.getId(), "KEY-A1-M1", deprReq(m4));

        // Skip month m4+1 and try m4+2 -> rejected
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                propertyA.getId(), asset1.getId(), "KEY-SKIP", deprReq(m4.plusMonths(2))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Prior depreciation month");

        // Incompatible policy change on already-started schedule -> rejected
        depreciationService.approveDepreciationPolicy(
                propertyA.getId(), "KEY-PF-2",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.FULL_MONTH_IN_SERVICE, m4.plusMonths(1))
        );
        assertThatThrownBy(() -> depreciationService.postMonthlyDepreciation(
                propertyA.getId(), asset1.getId(), "KEY-INCOMPAT", deprReq(m4.plusMonths(1))))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Cannot change partialMonthConvention");

        // Approve compatible v3 policy on propertyA so asset2 can post concurrently with a new policy on propertyB
        approveAssetPolicy(propertyB.getId(), AssetDepreciationMethod.STRAIGHT_LINE, 3);
        depreciationService.approveDepreciationPolicy(
                propertyB.getId(), "KEY-PB-POL",
                buildDeprPolicyReq(DepreciationPolicyStatus.APPROVED, PartialMonthConvention.FULL_MONTH_IN_SERVICE, m4)
        );
        FixedAssetResponse assetB = registerCashAsset(propertyB.getId(), "Asset B", "6000.00", "0.00", m4);

        // Concurrent posting of different assets succeeds independently
        ExecutorService exec = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        List<Throwable> errs = Collections.synchronizedList(new ArrayList<>());
        exec.submit(() -> {
            ready.countDown();
            try { start.await(); setupSecurityContext(UUID.randomUUID(), "a@lv.com");
                depreciationService.postMonthlyDepreciation(propertyA.getId(), asset2.getId(), "KEY-SEP-A2", deprReq(m4));
            } catch (Throwable t) { errs.add(t); } finally { done.countDown(); }
        });
        exec.submit(() -> {
            ready.countDown();
            try { start.await(); setupSecurityContext(UUID.randomUUID(), "b@eh.com");
                depreciationService.postMonthlyDepreciation(propertyB.getId(), assetB.getId(), "KEY-SEP-B1", deprReq(m4));
            } catch (Throwable t) { errs.add(t); } finally { done.countDown(); }
        });
        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        done.await(15, TimeUnit.SECONDS);
        exec.shutdownNow();
        assertThat(errs).isEmpty();

        // Direct SQL bypass tests on propertyB (using polB):
        // 1. Incomplete current month rejected by DB trigger
        LocalDate currMonth = today.withDayOfMonth(1);
        LocalDate currMonthEnd = currMonth.withDayOfMonth(currMonth.lengthOfMonth());
        ensureOpenPeriodForMonth(propertyB.getId(), currMonth);
        UUID expB = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '5400'", UUID.class, propertyB.getId());
        UUID accumB = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1590'", UUID.class, propertyB.getId());
        UUID cashB = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, propertyB.getId());
        UUID currPeriodB = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' AND ? BETWEEN start_date AND end_date LIMIT 1",
                UUID.class, propertyB.getId(), Date.valueOf(currMonthEnd));
        UUID polBId = appJdbcTemplate.queryForObject(
                "SELECT id FROM property_depreciation_policies WHERE property_id = ? ORDER BY policy_version DESC LIMIT 1",
                UUID.class, propertyB.getId());

        UUID futEntryId = UUID.randomUUID();
        UUID futJournalId = UUID.randomUUID();
        assertThatThrownBy(() -> {
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_entries (
                        id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date,
                        entry_type, source_type, source_id, description, currency, total_amount, status, created_by
                    ) VALUES (?, ?, 'JRN-INC-DEP', ?, ?, ?, 'STANDARD', 'FIXED_ASSET_DEPRECIATION', ?, 'Incomplete', 'INR', 0.00, 'DRAFT', 'test')
                    """, futJournalId, propertyB.getId(), currPeriodB, Date.valueOf(today), Date.valueOf(today), futEntryId);
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount)
                    VALUES (?, ?, ?, 1, ?, 2000.00, 0.00), (?, ?, ?, 2, ?, 0.00, 2000.00)
                    """, UUID.randomUUID(), propertyB.getId(), futJournalId, expB,
                    UUID.randomUUID(), propertyB.getId(), futJournalId, accumB);
            appJdbcTemplate.execute("SELECT fn_post_journal_entry('" + futJournalId + "'::UUID, 'test')");
            appJdbcTemplate.update("""
                    INSERT INTO fixed_asset_depreciation_entries (
                        id, property_id, fixed_asset_id, depreciation_month, accounting_date, accounting_period_id,
                        depreciation_amount, cumulative_depreciation, remaining_net_book_value, currency, depreciation_method,
                        depreciation_policy_id, depreciation_policy_version, asset_policy_id, asset_policy_version,
                        expense_account_id, accum_depr_account_id, journal_entry_id, status, posted_at, created_by,
                        idempotency_key, request_fingerprint
                    ) VALUES (
                        ?, ?, ?, ?, ?, ?, 2000.00, 4000.00, 2000.00, 'INR', 'STRAIGHT_LINE',
                        ?, 1, ?, ?, ?, ?, ?, 'POSTED', CURRENT_TIMESTAMP, 'test', 'KEY-INC-DB', 'FP-INC'
                    )
                    """, futEntryId, propertyB.getId(), assetB.getId(), Date.valueOf(currMonth), Date.valueOf(today), currPeriodB,
                    polBId, assetB.getPolicyId(), assetB.getPolicyVersion(), expB, accumB, futJournalId);
        }).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("has not completed");

        // 2. Wrong journal credit account (1010 instead of 1590) rejected by DB trigger
        LocalDate m3 = m4.plusMonths(1);
        LocalDate m3End = m3.withDayOfMonth(m3.lengthOfMonth());
        UUID m3PeriodB = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' AND ? BETWEEN start_date AND end_date LIMIT 1",
                UUID.class, propertyB.getId(), Date.valueOf(m3End));
        UUID badAcctEntryId = UUID.randomUUID();
        UUID badAcctJournalId = UUID.randomUUID();
        assertThatThrownBy(() -> {
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_entries (
                        id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date,
                        entry_type, source_type, source_id, description, currency, total_amount, status, created_by
                    ) VALUES (?, ?, 'JRN-BADACCT-DEP', ?, ?, ?, 'STANDARD', 'FIXED_ASSET_DEPRECIATION', ?, 'Bad acct', 'INR', 0.00, 'DRAFT', 'test')
                    """, badAcctJournalId, propertyB.getId(), m3PeriodB, Date.valueOf(m3End), Date.valueOf(m3End), badAcctEntryId);
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount)
                    VALUES (?, ?, ?, 1, ?, 2000.00, 0.00), (?, ?, ?, 2, ?, 0.00, 2000.00)
                    """, UUID.randomUUID(), propertyB.getId(), badAcctJournalId, expB,
                    UUID.randomUUID(), propertyB.getId(), badAcctJournalId, cashB);
            appJdbcTemplate.execute("SELECT fn_post_journal_entry('" + badAcctJournalId + "'::UUID, 'test')");
            appJdbcTemplate.update("""
                    INSERT INTO fixed_asset_depreciation_entries (
                        id, property_id, fixed_asset_id, depreciation_month, accounting_date, accounting_period_id,
                        depreciation_amount, cumulative_depreciation, remaining_net_book_value, currency, depreciation_method,
                        depreciation_policy_id, depreciation_policy_version, asset_policy_id, asset_policy_version,
                        expense_account_id, accum_depr_account_id, journal_entry_id, status, posted_at, created_by,
                        idempotency_key, request_fingerprint
                    ) VALUES (
                        ?, ?, ?, ?, ?, ?, 2000.00, 4000.00, 2000.00, 'INR', 'STRAIGHT_LINE',
                        ?, 1, ?, ?, ?, ?, ?, 'POSTED', CURRENT_TIMESTAMP, 'test', 'KEY-BADACCT-DB', 'FP-BADACCT'
                    )
                    """, badAcctEntryId, propertyB.getId(), assetB.getId(), Date.valueOf(m3), Date.valueOf(m3End), m3PeriodB,
                    polBId, assetB.getPolicyId(), assetB.getPolicyVersion(), expB, accumB, badAcctJournalId);
        }).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("lines do not match");
    }

    private void approveAssetPolicyWithEffectiveDate(UUID propertyId, AssetDepreciationMethod method, int usefulLifeMonths, LocalDate effectiveDate) {
        Map<FixedAssetCategory, Integer> lives = new EnumMap<>(FixedAssetCategory.class);
        for (FixedAssetCategory c : FixedAssetCategory.values()) {
            lives.put(c, usefulLifeMonths);
        }
        PropertyAssetPolicyCreateRequest req = new PropertyAssetPolicyCreateRequest();
        req.setCapitalizationStatus(AssetCapitalizationStatus.APPROVED);
        req.setTaxBasisStatus(AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED);
        req.setCapitalizationThresholdAmount(new BigDecimal("1000.00"));
        req.setCapitalizationRuleSummary("Test policy");
        req.setRepairsVsCapitalPolicy("Test repairs");
        req.setInServiceDatePolicy("Test in-service");
        req.setSalvageValuePolicy("Test salvage");
        req.setDefaultDepreciationMethod(method);
        req.setCategoryUsefulLivesMonths(lives);
        req.setSupportingPolicyReference("POL-V23-TEST");
        req.setEffectiveDate(effectiveDate);
        fixedAssetService.approveAssetPolicy(propertyId, "KEY-AP-" + UUID.randomUUID(), req);
    }

    private void ensureOpenPeriodForMonth(UUID propertyId, LocalDate monthStart) {
        LocalDate mEnd = monthStart.withDayOfMonth(monthStart.lengthOfMonth());
        int fy = monthStart.getMonthValue() >= 4 ? monthStart.getYear() : monthStart.getYear() - 1;
        int pNum = ((monthStart.getMonthValue() - 4 + 12) % 12) + 1;
        createAdminJdbcTemplate().update("""
                INSERT INTO finance_accounting_periods (property_id, period_name, fiscal_year, period_number, start_date, end_date, status)
                VALUES (?, ?, ?, ?, ?, ?, 'OPEN')
                ON CONFLICT DO NOTHING
                """, propertyId, "FY" + fy + "-M" + pNum, fy, pNum, Date.valueOf(monthStart), Date.valueOf(mEnd));
    }

    private void approveAssetPolicy(UUID propertyId, AssetDepreciationMethod method, int usefulLifeMonths) {
        Map<FixedAssetCategory, Integer> lives = new EnumMap<>(FixedAssetCategory.class);
        for (FixedAssetCategory c : FixedAssetCategory.values()) {
            lives.put(c, usefulLifeMonths);
        }
        PropertyAssetPolicyCreateRequest req = new PropertyAssetPolicyCreateRequest();
        req.setCapitalizationStatus(AssetCapitalizationStatus.APPROVED);
        req.setTaxBasisStatus(AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED);
        req.setCapitalizationThresholdAmount(new BigDecimal("1000.00"));
        req.setCapitalizationRuleSummary("Test policy");
        req.setRepairsVsCapitalPolicy("Test repairs");
        req.setInServiceDatePolicy("Test in-service");
        req.setSalvageValuePolicy("Test salvage");
        req.setDefaultDepreciationMethod(method);
        req.setCategoryUsefulLivesMonths(lives);
        req.setSupportingPolicyReference("POL-V23-TEST");
        req.setEffectiveDate(today.minusMonths(6));
        fixedAssetService.approveAssetPolicy(propertyId, "KEY-AP-" + UUID.randomUUID(), req);
    }

    private PropertyDepreciationPolicyCreateRequest buildDeprPolicyReq(
            DepreciationPolicyStatus status,
            PartialMonthConvention convention,
            LocalDate effectiveDate
    ) {
        PropertyDepreciationPolicyCreateRequest req = new PropertyDepreciationPolicyCreateRequest();
        req.setStatus(status);
        req.setPartialMonthConvention(convention);
        req.setIdleAssetTreatment(IdleAssetDepreciationTreatment.CONTINUE_DEPRECIATION);
        req.setEffectiveDate(effectiveDate);
        req.setSupportingPolicyReference("DEPR-POL-2026");
        req.setApprovalRationale("Approved straight-line monthly depreciation policy");
        return req;
    }

    private FixedAssetResponse registerCashAsset(UUID propertyId, String name, String cost, String salvage, LocalDate inServiceDate) {
        FixedAssetCreateRequest req = new FixedAssetCreateRequest();
        req.setAssetName(name);
        req.setAssetCategory(FixedAssetCategory.FURNITURE_AND_FIXTURES);
        req.setDescription("Asset " + name);
        req.setAcquisitionMethod(FixedAssetAcquisitionMethod.CASH_PURCHASE);
        req.setAcquisitionDate(inServiceDate);
        req.setInServiceDate(inServiceDate);
        req.setAccountingDate(today);
        req.setAcquisitionCost(new BigDecimal(cost));
        req.setSalvageValue(new BigDecimal(salvage));
        req.setCurrency("INR");
        req.setEvidenceReference("INV-" + UUID.randomUUID().toString().substring(0, 8));
        req.setCashDisbursementAcknowledged(true);
        req.setVerificationNotes("Cash voucher verified");
        return fixedAssetService.registerFixedAsset(propertyId, "KEY-FA-" + UUID.randomUUID(), req);
    }

    private FixedAssetDepreciationCreateRequest deprReq(LocalDate month) {
        FixedAssetDepreciationCreateRequest req = new FixedAssetDepreciationCreateRequest();
        req.setDepreciationMonth(month);
        return req;
    }

    private void assertJournalLines(UUID journalEntryId, String expectedDebitCode, String expectedCreditCode, BigDecimal expectedAmount) {
        List<Map<String, Object>> lines = appJdbcTemplate.queryForList("""
                SELECT a.account_code, jl.debit_amount, jl.credit_amount
                FROM finance_journal_lines jl
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE jl.journal_entry_id = ?
                ORDER BY jl.line_number ASC
                """, journalEntryId);
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0).get("account_code")).isEqualTo(expectedDebitCode);
        assertThat((BigDecimal) lines.get(0).get("debit_amount")).isEqualByComparingTo(expectedAmount);
        assertThat(lines.get(1).get("account_code")).isEqualTo(expectedCreditCode);
        assertThat((BigDecimal) lines.get(1).get("credit_amount")).isEqualByComparingTo(expectedAmount);
    }

    private Property createProperty(String name, String code) {
        Property p = new Property();
        p.setName(name);
        p.setCode(code);
        p.setAddressLine1("Mall Road");
        p.setCity("Nainital");
        p.setState("Uttarakhand");
        p.setCountry("India");
        p.setTimezone("Asia/Kolkata");
        p.setActive(true);
        p = propertyRepository.saveAndFlush(p);
        createdPropertyIds.add(p.getId());
        return p;
    }

    private void initializePropertyFinances(UUID propertyId, LocalDate cutoverMonthStart) {
        createAdminJdbcTemplate().execute(
                "SELECT fn_initialize_property_finances('" + propertyId + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + cutoverMonthStart + "'::DATE)"
        );
    }

    private void ensureOpenMonthlyPeriods(UUID propertyId, int monthsCount) {
        JdbcTemplate admin = createAdminJdbcTemplate();
        LocalDate start = today.minusMonths(6).withDayOfMonth(1);
        for (int i = 1; i < monthsCount; i++) {
            LocalDate mStart = start.plusMonths(i);
            LocalDate mEnd = mStart.withDayOfMonth(mStart.lengthOfMonth());
            int fy = mStart.getMonthValue() >= 4 ? mStart.getYear() : mStart.getYear() - 1;
            int pNum = ((mStart.getMonthValue() - 4 + 12) % 12) + 1;
            admin.update("""
                    INSERT INTO finance_accounting_periods (property_id, period_name, fiscal_year, period_number, start_date, end_date, status)
                    VALUES (?, ?, ?, ?, ?, ?, 'OPEN')
                    ON CONFLICT DO NOTHING
                    """, propertyId, "FY" + fy + "-M" + pNum, fy, pNum, Date.valueOf(mStart), Date.valueOf(mEnd));
        }
    }

    private JdbcTemplate createAdminJdbcTemplate() {
        DriverManagerDataSource ds = new DriverManagerDataSource();
        ds.setDriverClassName("org.postgresql.Driver");
        ds.setUrl(environment.getProperty("spring.datasource.url"));
        ds.setUsername("pms_admin");
        ds.setPassword(environment.getProperty("TEST_FLYWAY_PASSWORD", "disposable_pass"));
        return new JdbcTemplate(ds);
    }

    private void setupSecurityContext(UUID userId, String email) {
        AuthenticatedStaffPrincipal principal = new AuthenticatedStaffPrincipal(userId, email, "Owner", "Admin");
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        SecurityContextHolder.setContext(ctx);
    }
}
