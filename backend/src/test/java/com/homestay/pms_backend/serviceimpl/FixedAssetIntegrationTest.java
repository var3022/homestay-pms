package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FinanceVendorCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetLocationUpdateRequest;
import com.homestay.pms_backend.dto.request.PropertyAssetPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceVendorResponse;
import com.homestay.pms_backend.dto.response.FixedAssetResponse;
import com.homestay.pms_backend.dto.response.PropertyAssetPolicyResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.AssetCapitalizationStatus;
import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.AssetTaxBasisStatus;
import com.homestay.pms_backend.enums.FixedAssetAcquisitionMethod;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import com.homestay.pms_backend.enums.FixedAssetOperationalStatus;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.service.FixedAssetService;
import com.homestay.pms_backend.service.OperatingExpenseService;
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
@DisplayName("Step 3.4.3.13B.10B: V22 Fixed Assets Foundation Integration Tests")
class FixedAssetIntegrationTest {

    @Autowired
    private FixedAssetService fixedAssetService;

    @Autowired
    private OperatingExpenseService operatingExpenseService;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private JdbcTemplate appJdbcTemplate;

    @Autowired
    private Environment environment;

    private final List<UUID> createdPropertyIds = new ArrayList<>();
    private Property propertyA;
    private Property propertyB;
    private UUID roomAId;
    private UUID roomBId;
    private LocalDate today;

    @BeforeEach
    void setUp() {
        today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        String suffix = UUID.randomUUID().toString().substring(0, 6);
        propertyA = createProperty("La Vivante Asset " + suffix, "LV" + suffix);
        propertyB = createProperty("El Hogar Asset " + suffix, "EH" + suffix);

        initializePropertyFinances(propertyA.getId());
        initializePropertyFinances(propertyB.getId());

        roomAId = createRoomFixture(propertyA.getId(), "101");
        roomBId = createRoomFixture(propertyB.getId(), "201");

        setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        if (createdPropertyIds.isEmpty()) {
            return;
        }
        JdbcTemplate admin = createAdminJdbcTemplate();
        admin.execute("ALTER TABLE fixed_assets DISABLE TRIGGER trg_enforce_fixed_asset_integrity;");
        admin.execute("ALTER TABLE property_asset_policies DISABLE TRIGGER trg_enforce_property_asset_policy_immutability;");
        admin.execute("ALTER TABLE finance_vendors DISABLE TRIGGER trg_enforce_finance_vendor_integrity;");
        admin.execute("ALTER TABLE finance_journal_lines DISABLE TRIGGER trg_finance_journal_lines_parent_lock;");
        admin.execute("ALTER TABLE finance_journal_entries DISABLE TRIGGER trg_finance_journal_entries_immutable;");
        admin.execute("ALTER TABLE finance_audit_events DISABLE TRIGGER trg_finance_audit_events_immutable;");
        admin.execute("ALTER TABLE finance_accounting_periods DISABLE TRIGGER trg_finance_accounting_periods_immutable;");
        admin.execute("ALTER TABLE property_financial_settings DISABLE TRIGGER trg_property_financial_settings_immutability;");

        try {
            for (UUID propId : createdPropertyIds) {
                admin.update("DELETE FROM fixed_assets WHERE property_id = ?", propId);
                admin.update("DELETE FROM property_asset_policies WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_vendors WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_journal_lines WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_journal_entries WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_audit_events WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_accounting_periods WHERE property_id = ?", propId);
                admin.update("DELETE FROM finance_accounts WHERE property_id = ?", propId);
                admin.update("DELETE FROM property_financial_settings WHERE property_id = ?", propId);
                admin.update("DELETE FROM api_idempotency_keys WHERE property_id = ?", propId);
                admin.update("DELETE FROM rooms WHERE property_id = ?", propId);
                admin.update("DELETE FROM room_types WHERE property_id = ?", propId);
                admin.update("DELETE FROM properties WHERE id = ?", propId);
            }
        } finally {
            admin.execute("ALTER TABLE fixed_assets ENABLE TRIGGER trg_enforce_fixed_asset_integrity;");
            admin.execute("ALTER TABLE property_asset_policies ENABLE TRIGGER trg_enforce_property_asset_policy_immutability;");
            admin.execute("ALTER TABLE finance_vendors ENABLE TRIGGER trg_enforce_finance_vendor_integrity;");
            admin.execute("ALTER TABLE finance_journal_lines ENABLE TRIGGER trg_finance_journal_lines_parent_lock;");
            admin.execute("ALTER TABLE finance_journal_entries ENABLE TRIGGER trg_finance_journal_entries_immutable;");
            admin.execute("ALTER TABLE finance_audit_events ENABLE TRIGGER trg_finance_audit_events_immutable;");
            admin.execute("ALTER TABLE finance_accounting_periods ENABLE TRIGGER trg_finance_accounting_periods_immutable;");
            admin.execute("ALTER TABLE property_financial_settings ENABLE TRIGGER trg_property_financial_settings_immutability;");
            createdPropertyIds.clear();
        }
    }

    @Test
    @DisplayName("A & B & C & D. Asset GL accounts initialized, V7-V20 accounts preserved, SECURITY DEFINER preserved")
    void testABCD_AccountsAndInitCompatibility() {
        List<String> codes = appJdbcTemplate.queryForList(
                "SELECT account_code FROM finance_accounts WHERE property_id = ? ORDER BY account_code",
                String.class, propertyA.getId()
        );
        assertThat(codes).contains("1010", "1020", "1510", "1520", "1530", "1590", "2010", "3010", "5000", "5400");
        assertThat(codes).hasSize(31);

        Map<String, Object> contra = appJdbcTemplate.queryForMap(
                "SELECT account_type, account_category, normal_balance, is_contra FROM finance_accounts WHERE property_id = ? AND account_code = '1590'",
                propertyA.getId()
        );
        assertThat(contra.get("account_type")).isEqualTo("ASSET");
        assertThat(contra.get("account_category")).isEqualTo("CONTRA_ASSET");
        assertThat(contra.get("normal_balance")).isEqualTo("CREDIT");
        assertThat(contra.get("is_contra")).isEqualTo(true);

        Map<String, Object> fnMeta = appJdbcTemplate.queryForMap("""
                SELECT p.prosecdef, has_function_privilege('public', p.oid, 'EXECUTE') AS public_exec
                FROM pg_proc p
                WHERE p.proname = 'fn_initialize_property_finances'
                """);
        assertThat(fnMeta.get("prosecdef")).isEqualTo(true);
        assertThat(fnMeta.get("public_exec")).isEqualTo(false);
    }

    @Test
    @DisplayName("E & F & G & H. Policy gates (UNVERIFIED, INPUT_TAX_SPLIT_REQUIRED), versioning, and immutability")
    void testEFGH_PolicyGatesVersioningAndImmutability() {
        // E. No policy -> rejected
        FixedAssetCreateRequest cashAcReq = cashAssetRequest("Daikin Split AC", FixedAssetCategory.AIR_CONDITIONERS, "45000.00");
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-NO-POL", cashAcReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("UNVERIFIED");

        // F. Policy with UNVERIFIED or INPUT_TAX_SPLIT_REQUIRED -> rejected
        PropertyAssetPolicyCreateRequest splitReq = buildPolicyRequest(
                AssetCapitalizationStatus.APPROVED, AssetTaxBasisStatus.INPUT_TAX_SPLIT_REQUIRED
        );
        PropertyAssetPolicyResponse v1 = fixedAssetService.approveAssetPolicy(propertyA.getId(), "KEY-POL-1", splitReq);
        assertThat(v1.getPolicyVersion()).isEqualTo(1);

        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-SPLIT", cashAcReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("INPUT_TAX_SPLIT_REQUIRED");

        // G. Approved new version -> v2
        PropertyAssetPolicyResponse v2 = fixedAssetService.approveAssetPolicy(
                propertyA.getId(), "KEY-POL-2",
                buildPolicyRequest(AssetCapitalizationStatus.APPROVED, AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED)
        );
        assertThat(v2.getPolicyVersion()).isEqualTo(2);

        // H. Policy mutation/delete rejected
        JdbcTemplate admin = createAdminJdbcTemplate();
        assertThatThrownBy(() -> admin.update(
                "UPDATE property_asset_policies SET tax_basis_status = 'UNVERIFIED' WHERE id = ?", v2.getId()
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> admin.update(
                "DELETE FROM property_asset_policies WHERE id = ?", v2.getId()
        )).isInstanceOf(DataAccessException.class);
    }

    @Test
    @DisplayName("I & J & K & Q & R & T & U & AD. Cash & Bank acquisitions, category mapping, exact 2-line POSTED journals, no AP/Exp contamination")
    void testIJKQRTUAD_CashAndBankAcquisitionsAndJournals() {
        approveStandardPolicy(propertyA.getId());

        // I. Cash purchase -> 1510 Furniture & Fixtures
        FixedAssetCreateRequest bedReq = cashAssetRequest("Teak King Bed", FixedAssetCategory.BEDS_AND_MATTRESSES, "32000.00");
        bedReq.setRoomId(roomAId);
        FixedAssetResponse bed = fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-BED-1", bedReq);
        assertThat(bed.getStatus()).isEqualTo("POSTED");
        assertThat(bed.getVerificationMode()).isEqualTo(PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED);
        assertJournalLines(bed.getJournalEntryId(), "1510", "1010", "32000.00");

        // J & K. Bank purchase -> 1530 Computers & IT Equipment
        FixedAssetCreateRequest laptopReq = bankAssetRequest("Front Desk Laptop", FixedAssetCategory.COMPUTERS_AND_IT, "58000.00", "UTR-FA-58000");
        FixedAssetResponse laptop = fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-LAP-1", laptopReq);
        assertThat(laptop.getVerificationMode()).isEqualTo(PaymentVerificationMode.MANUAL_STAFF_ATTESTATION);
        assertJournalLines(laptop.getJournalEntryId(), "1530", "1020", "58000.00");

        // K. Appliances -> 1520
        FixedAssetCreateRequest acReq = bankAssetRequest("LG Inverter AC", FixedAssetCategory.AIR_CONDITIONERS, "41000.00", "UTR-FA-41000");
        FixedAssetResponse ac = fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-AC-1", acReq);
        assertJournalLines(ac.getJournalEntryId(), "1520", "1020", "41000.00");

        // T & U. Verification failures
        FixedAssetCreateRequest unackCash = cashAssetRequest("Chair", FixedAssetCategory.FURNITURE_AND_FIXTURES, "5000.00");
        unackCash.setCashDisbursementAcknowledged(false);
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-UNACK", unackCash))
                .isInstanceOf(BusinessValidationException.class);

        FixedAssetCreateRequest unverifiedBank = bankAssetRequest("Fridge", FixedAssetCategory.REFRIGERATORS, "22000.00", "UTR-NO");
        unverifiedBank.setBankDebitVerified(false);
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-UNVER", unverifiedBank))
                .isInstanceOf(BusinessValidationException.class);

        // AD. Verify zero AP (2010), Expense (5xxx), Revenue (4xxx), or Guest AR (1100) contamination
        Integer contaminationCount = appJdbcTemplate.queryForObject("""
                SELECT COUNT(*) FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON jl.journal_entry_id = je.id
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE je.property_id = ?
                  AND je.source_type = 'FIXED_ASSET_ACQUISITION'
                  AND a.account_code IN ('1100', '2010', '2100', '3010', '4000', '5000', '5400')
                """, Integer.class, propertyA.getId());
        assertThat(contaminationCount).isZero();
    }

    @Test
    @DisplayName("L & M & N & O & P. Cross-property vendor/room rejection, amount/currency, closed period, and books-locked date")
    void testLMNOP_ValidationAndPeriodGuards() {
        approveStandardPolicy(propertyA.getId());

        FinanceVendorCreateRequest vReq = new FinanceVendorCreateRequest();
        vReq.setVendorName("Vendor B");
        FinanceVendorResponse vendorB = operatingExpenseService.registerVendor(propertyB.getId(), vReq);

        FixedAssetCreateRequest wrongVendor = cashAssetRequest("Sofa", FixedAssetCategory.FURNITURE_AND_FIXTURES, "25000.00");
        wrongVendor.setVendorId(vendorB.getId());
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-WV", wrongVendor))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not belong");

        FixedAssetCreateRequest wrongRoom = cashAssetRequest("Sofa", FixedAssetCategory.FURNITURE_AND_FIXTURES, "25000.00");
        wrongRoom.setRoomId(roomBId);
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-WR", wrongRoom))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not belong");

        FixedAssetCreateRequest badCurrency = cashAssetRequest("Sofa", FixedAssetCategory.FURNITURE_AND_FIXTURES, "25000.00");
        badCurrency.setCurrency("USD");
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-USD", badCurrency))
                .isInstanceOf(BusinessValidationException.class);

        FixedAssetCreateRequest zeroCost = cashAssetRequest("Sofa", FixedAssetCategory.FURNITURE_AND_FIXTURES, "0.00");
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-ZERO", zeroCost))
                .isInstanceOf(BusinessValidationException.class);

        // Books locked
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?",
                Date.valueOf(today), propertyA.getId()
        );
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(
                propertyA.getId(), "KEY-LOCKED", cashAssetRequest("Table", FixedAssetCategory.FURNITURE_AND_FIXTURES, "12000.00")
        )).isInstanceOf(BusinessValidationException.class)
          .hasMessageContaining("locked accounting period");

        // Closed period
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = NULL WHERE property_id = ?",
                propertyA.getId()
        );
        createAdminJdbcTemplate().update(
                "UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP, closed_by = 'admin' WHERE property_id = ?",
                propertyA.getId()
        );
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(
                propertyA.getId(), "KEY-CLOSED", cashAssetRequest("Table", FixedAssetCategory.FURNITURE_AND_FIXTURES, "12000.00")
        )).isInstanceOf(BusinessValidationException.class)
          .hasMessageContaining("No OPEN accounting period");
    }

    @Test
    @DisplayName("S. Direct DB invalid journal rejection")
    void testS_DirectDbInvalidJournalRejected() {
        PropertyAssetPolicyResponse pol = approveStandardPolicy(propertyA.getId());
        UUID assetAcctId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1510'", UUID.class, propertyA.getId());
        UUID cashAcctId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, propertyA.getId());
        UUID bankAcctId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1020'", UUID.class, propertyA.getId());
        UUID periodId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' LIMIT 1", UUID.class, propertyA.getId());

        UUID badAssetId = UUID.randomUUID();
        UUID badJournalId = UUID.randomUUID();

        assertThatThrownBy(() -> {
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_entries (
                        id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date,
                        entry_type, source_type, source_id, description, currency, total_amount, status, created_by
                    ) VALUES (?, ?, 'JRN-BAD-FA', ?, ?, ?, 'STANDARD', 'FIXED_ASSET_ACQUISITION', ?, 'Bad FA', 'INR', 0.00, 'DRAFT', 'test')
                    """, badJournalId, propertyA.getId(), periodId, Date.valueOf(today), Date.valueOf(today), badAssetId);
            // Wrong credit account (1020 for CASH_PURCHASE)
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount)
                    VALUES (?, ?, ?, 1, ?, 10000.00, 0.00), (?, ?, ?, 2, ?, 0.00, 10000.00)
                    """, UUID.randomUUID(), propertyA.getId(), badJournalId, assetAcctId,
                    UUID.randomUUID(), propertyA.getId(), badJournalId, bankAcctId);
            appJdbcTemplate.execute("SELECT fn_post_journal_entry('" + badJournalId + "'::UUID, 'test')");
            appJdbcTemplate.update("""
                    INSERT INTO fixed_assets (
                        id, property_id, asset_code, asset_name, asset_category, description,
                        acquisition_method, acquisition_date, in_service_date, accounting_date,
                        acquisition_cost, salvage_value, useful_life_months, depreciation_method, currency,
                        policy_id, policy_version, asset_account_id, payment_account_id, journal_entry_id,
                        status, verification_mode, external_reference, evidence_reference, verification_notes,
                        verified_at, verified_by, posted_at, created_by, operational_status,
                        idempotency_key, request_fingerprint
                    ) VALUES (
                        ?, ?, 'FA-BAD-1', 'Bad Chair', 'FURNITURE_AND_FIXTURES', 'Bad test',
                        'CASH_PURCHASE', ?, ?, ?, 10000.00, 0.00, 120, 'STRAIGHT_LINE', 'INR',
                        ?, ?, ?, ?, ?, 'POSTED', 'PHYSICAL_CASH_ACKNOWLEDGED', 'CASH', 'INV-BAD', 'Notes',
                        CURRENT_TIMESTAMP, 'test', CURRENT_TIMESTAMP, 'test', 'IN_SERVICE', 'KEY-BAD-DB', 'FP-BAD'
                    )
                    """, badAssetId, propertyA.getId(), Date.valueOf(today), Date.valueOf(today), Date.valueOf(today),
                    pol.getId(), pol.getPolicyVersion(), assetAcctId, cashAcctId, badJournalId);
        }).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("lines do not match");
    }

    @Test
    @DisplayName("V & W & X & Y. Duplicate bank reference, durable idempotency, cleanup replay, and 6-way concurrency")
    void testVWXY_DuplicateBankRefIdempotencyAndConcurrency() throws Exception {
        approveStandardPolicy(propertyA.getId());
        approveStandardPolicy(propertyB.getId());

        // V. Duplicate bank reference blocked in same property, allowed in other property
        fixedAssetService.registerFixedAsset(
                propertyA.getId(), "KEY-BREF-1",
                bankAssetRequest("AC 1", FixedAssetCategory.AIR_CONDITIONERS, "38000.00", "UTR-SHARED-01")
        );
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(
                propertyA.getId(), "KEY-BREF-2",
                bankAssetRequest("AC 2", FixedAssetCategory.AIR_CONDITIONERS, "38000.00", " utr-shared-01 ")
        )).isInstanceOf(BusinessValidationException.class)
          .hasMessageContaining("already been used");

        FixedAssetResponse propBAc = fixedAssetService.registerFixedAsset(
                propertyB.getId(), "KEY-BREF-3",
                bankAssetRequest("AC Prop B", FixedAssetCategory.AIR_CONDITIONERS, "38000.00", "UTR-SHARED-01")
        );
        assertThat(propBAc.getStatus()).isEqualTo("POSTED");

        // W & X. Durable idempotent replay + conflict + replay after HTTP cleanup
        FixedAssetCreateRequest wmReq = cashAssetRequest("Bosch Washing Machine", FixedAssetCategory.WASHING_MACHINES, "34000.00");
        IdempotentResult<FixedAssetResponse> first = fixedAssetService.registerFixedAssetIdempotent(propertyA.getId(), "KEY-WM-1", wmReq);
        assertThat(first.replayed()).isFalse();

        IdempotentResult<FixedAssetResponse> second = fixedAssetService.registerFixedAssetIdempotent(propertyA.getId(), "KEY-WM-1", wmReq);
        assertThat(second.replayed()).isTrue();
        assertThat(second.data().getId()).isEqualTo(first.data().getId());

        FixedAssetCreateRequest conflictReq = cashAssetRequest("Bosch Washing Machine", FixedAssetCategory.WASHING_MACHINES, "35000.00");
        assertThatThrownBy(() -> fixedAssetService.registerFixedAssetIdempotent(propertyA.getId(), "KEY-WM-1", conflictReq))
                .isInstanceOf(IdempotencyConflictException.class);

        createAdminJdbcTemplate().update("DELETE FROM api_idempotency_keys WHERE idempotency_key = 'KEY-WM-1'");
        IdempotentResult<FixedAssetResponse> afterPurge = fixedAssetService.registerFixedAssetIdempotent(propertyA.getId(), "KEY-WM-1", wmReq);
        assertThat(afterPurge.replayed()).isTrue();
        assertThat(afterPurge.data().getId()).isEqualTo(first.data().getId());

        // Y. 6-way concurrent identical submission -> 1 asset created
        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<FixedAssetResponse> ok = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> err = Collections.synchronizedList(new ArrayList<>());
        FixedAssetCreateRequest concReq = cashAssetRequest("Concurrent Fridge", FixedAssetCategory.REFRIGERATORS, "29000.00");

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
                    ok.add(fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-CONC-FA", concReq));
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
                "SELECT COUNT(*) FROM fixed_assets WHERE property_id = ? AND idempotency_key = 'KEY-CONC-FA'",
                Integer.class, propertyA.getId()
        );
        assertThat(count).isEqualTo(1);
        assertThat(ok.size() + err.size()).isEqualTo(threads);
    }

    @Test
    @DisplayName("Z & AA & AB & AC. Financial immutability, audited operational update, and atomic rollback")
    void testZAAABAC_ImmutabilityOperationalUpdateAndRollback() {
        approveStandardPolicy(propertyA.getId());
        FixedAssetResponse created = fixedAssetService.registerFixedAsset(
                propertyA.getId(), "KEY-OPS-1",
                cashAssetRequest("Dining Table", FixedAssetCategory.FURNITURE_AND_FIXTURES, "28000.00")
        );

        // AA. Operational update succeeds and records audit event
        FixedAssetLocationUpdateRequest locReq = new FixedAssetLocationUpdateRequest();
        locReq.setAssetName("Main Dining Table");
        locReq.setDescription("6-seater teak dining table");
        locReq.setRoomId(roomAId);
        locReq.setLocationLabel("Ground Floor Dining");
        locReq.setOperationalStatus(FixedAssetOperationalStatus.UNDER_MAINTENANCE);

        FixedAssetResponse updated = fixedAssetService.updateFixedAssetLocation(propertyA.getId(), created.getId(), locReq);
        assertThat(updated.getAssetName()).isEqualTo("Main Dining Table");
        assertThat(updated.getRoomId()).isEqualTo(roomAId);
        assertThat(updated.getOperationalStatus()).isEqualTo(FixedAssetOperationalStatus.UNDER_MAINTENANCE);
        assertThat(updated.getAcquisitionCost()).isEqualByComparingTo("28000.00");

        Integer auditCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE property_id = ? AND aggregate_id = ? AND event_type = 'FIXED_ASSET_OPERATIONAL_UPDATED'",
                Integer.class, propertyA.getId(), created.getId()
        );
        assertThat(auditCount).isEqualTo(1);

        // Z & AB. Financial-field mutation and delete rejected
        JdbcTemplate admin = createAdminJdbcTemplate();
        assertThatThrownBy(() -> admin.update(
                "UPDATE fixed_assets SET acquisition_cost = 99999.00 WHERE id = ?", created.getId()
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> admin.update(
                "DELETE FROM fixed_assets WHERE id = ?", created.getId()
        )).isInstanceOf(DataAccessException.class);

        // AC. Atomic rollback when 1010 is disabled
        admin.update("UPDATE finance_accounts SET is_active = FALSE WHERE property_id = ? AND account_code = '1010'", propertyA.getId());
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(
                propertyA.getId(), "KEY-ROLLBACK",
                cashAssetRequest("Rollback Chair", FixedAssetCategory.FURNITURE_AND_FIXTURES, "8000.00")
        )).isInstanceOf(BusinessValidationException.class);

        Integer assetCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM fixed_assets WHERE property_id = ? AND idempotency_key = 'KEY-ROLLBACK'",
                Integer.class, propertyA.getId()
        );
        assertThat(assetCount).isZero();
    }

    @Test
    @DisplayName("AF. Effective-date selection, server-derived approver, tax-registration gate, policy-to-asset consistency, and cross-property room update")
    void testAF_PolicyEffectiveDateTaxRegistrationAndConsistency() {
        PropertyAssetPolicyResponse v1 = approveStandardPolicy(propertyA.getId());
        assertThat(v1.getApprovedBy()).isEqualTo("admin@lavivante.com");

        // Future-effective policy v2 must NOT be selected for today's acquisition
        PropertyAssetPolicyCreateRequest futureReq = buildPolicyRequest(
                AssetCapitalizationStatus.APPROVED, AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED
        );
        futureReq.setEffectiveDate(today.plusDays(15));
        futureReq.setCapitalizationThresholdAmount(new BigDecimal("100000.00"));
        PropertyAssetPolicyResponse v2Future = fixedAssetService.approveAssetPolicy(propertyA.getId(), "KEY-POL-FUT", futureReq);
        assertThat(v2Future.getPolicyVersion()).isEqualTo(2);

        FixedAssetResponse assetUnderV1 = fixedAssetService.registerFixedAsset(
                propertyA.getId(), "KEY-V1-SEL",
                cashAssetRequest("Wardrobe", FixedAssetCategory.FURNITURE_AND_FIXTURES, "20000.00")
        );
        assertThat(assetUnderV1.getPolicyVersion()).isEqualTo(1);

        // Policy-to-asset consistency: below threshold, mismatched usefulLifeMonths, mismatched depreciationMethod
        FixedAssetCreateRequest belowThreshold = cashAssetRequest("Small Lamp", FixedAssetCategory.FURNITURE_AND_FIXTURES, "2000.00");
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-THRES", belowThreshold))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("below approved property capitalization threshold");

        FixedAssetCreateRequest wrongLife = cashAssetRequest("Bed", FixedAssetCategory.BEDS_AND_MATTRESSES, "25000.00");
        wrongLife.setUsefulLifeMonths(12);
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-LIFE", wrongLife))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not match approved policy useful life");

        FixedAssetCreateRequest wrongMethod = cashAssetRequest("Bed 2", FixedAssetCategory.BEDS_AND_MATTRESSES, "25000.00");
        wrongMethod.setDepreciationMethod(AssetDepreciationMethod.WDV);
        assertThatThrownBy(() -> fixedAssetService.registerFixedAsset(propertyA.getId(), "KEY-METH", wrongMethod))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not match approved policy method");

        // Cross-property room rejection on operational location update
        FixedAssetLocationUpdateRequest badRoomLoc = new FixedAssetLocationUpdateRequest();
        badRoomLoc.setRoomId(roomBId);
        assertThatThrownBy(() -> fixedAssetService.updateFixedAssetLocation(propertyA.getId(), assetUnderV1.getId(), badRoomLoc))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not belong");

        // Direct SQL INSERT referencing future-effective policy v2Future rejected by DB trigger
        UUID assetAcctId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1510'", UUID.class, propertyA.getId());
        UUID cashAcctId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, propertyA.getId());
        UUID periodId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' LIMIT 1", UUID.class, propertyA.getId());
        UUID futAssetId = UUID.randomUUID();
        UUID futJournalId = UUID.randomUUID();
        assertThatThrownBy(() -> {
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_entries (
                        id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date,
                        entry_type, source_type, source_id, description, currency, total_amount, status, created_by
                    ) VALUES (?, ?, 'JRN-FUT-FA', ?, ?, ?, 'STANDARD', 'FIXED_ASSET_ACQUISITION', ?, 'Future policy FA', 'INR', 0.00, 'DRAFT', 'test')
                    """, futJournalId, propertyA.getId(), periodId, Date.valueOf(today), Date.valueOf(today), futAssetId);
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount)
                    VALUES (?, ?, ?, 1, ?, 120000.00, 0.00), (?, ?, ?, 2, ?, 0.00, 120000.00)
                    """, UUID.randomUUID(), propertyA.getId(), futJournalId, assetAcctId,
                    UUID.randomUUID(), propertyA.getId(), futJournalId, cashAcctId);
            appJdbcTemplate.execute("SELECT fn_post_journal_entry('" + futJournalId + "'::UUID, 'test')");
            appJdbcTemplate.update("""
                    INSERT INTO fixed_assets (
                        id, property_id, asset_code, asset_name, asset_category, description,
                        acquisition_method, acquisition_date, in_service_date, accounting_date,
                        acquisition_cost, salvage_value, useful_life_months, depreciation_method, currency,
                        policy_id, policy_version, asset_account_id, payment_account_id, journal_entry_id,
                        status, verification_mode, external_reference, evidence_reference, verification_notes,
                        verified_at, verified_by, posted_at, created_by, operational_status,
                        idempotency_key, request_fingerprint
                    ) VALUES (
                        ?, ?, 'FA-FUT-1', 'Future Policy Asset', 'FURNITURE_AND_FIXTURES', 'Future policy test',
                        'CASH_PURCHASE', ?, ?, ?, 120000.00, 0.00, 120, 'STRAIGHT_LINE', 'INR',
                        ?, ?, ?, ?, ?, 'POSTED', 'PHYSICAL_CASH_ACKNOWLEDGED', 'CASH', 'INV-FUT', 'Notes',
                        CURRENT_TIMESTAMP, 'test', CURRENT_TIMESTAMP, 'test', 'IN_SERVICE', 'KEY-FUT-DB', 'FP-FUT'
                    )
                    """, futAssetId, propertyA.getId(), Date.valueOf(today), Date.valueOf(today), Date.valueOf(today),
                    v2Future.getId(), v2Future.getPolicyVersion(), assetAcctId, cashAcctId, futJournalId);
        }).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("effective_date");

        // Tax registration (is_tax_enabled = TRUE) blocks GROSS_CAPITALIZATION_APPROVED on propertyB
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET is_tax_enabled = TRUE, tax_id_number = '05ABCDE1234F1Z5' WHERE property_id = ?",
                propertyB.getId()
        );
        PropertyAssetPolicyCreateRequest taxGrossReq = buildPolicyRequest(
                AssetCapitalizationStatus.APPROVED, AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED
        );
        assertThatThrownBy(() -> fixedAssetService.approveAssetPolicy(propertyB.getId(), "KEY-TAX-BLOCK", taxGrossReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("registered tax ID");
    }

    @Test
    @DisplayName("AG. Direct pms_app SQL bypasses rejected for obsolete policy, tax settings, unverified/split tax basis, and cross-property policy; historical asset stays valid")
    void testAG_DirectSqlPolicyAndTaxSafeguards() {
        PropertyAssetPolicyResponse v1 = approveStandardPolicy(propertyA.getId());
        FixedAssetResponse historicalAsset = fixedAssetService.registerFixedAsset(
                propertyA.getId(), "KEY-HIST-1",
                cashAssetRequest("Historical Desk", FixedAssetCategory.FURNITURE_AND_FIXTURES, "18000.00")
        );
        assertThat(historicalAsset.getPolicyVersion()).isEqualTo(1);

        // Supersede v1 with v2 (same effectiveDate = today)
        PropertyAssetPolicyResponse v2 = fixedAssetService.approveAssetPolicy(
                propertyA.getId(), "KEY-SUP-V2",
                buildPolicyRequest(AssetCapitalizationStatus.APPROVED, AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED)
        );
        assertThat(v2.getPolicyVersion()).isEqualTo(2);

        // I. Historical posted asset remains valid and operationally updatable after v2 becomes effective
        FixedAssetLocationUpdateRequest locUpdate = new FixedAssetLocationUpdateRequest();
        locUpdate.setLocationLabel("Reception Lobby");
        FixedAssetResponse updatedHist = fixedAssetService.updateFixedAssetLocation(propertyA.getId(), historicalAsset.getId(), locUpdate);
        assertThat(updatedHist.getPolicyVersion()).isEqualTo(1);
        assertThat(updatedHist.getLocationLabel()).isEqualTo("Reception Lobby");

        // A. Direct pms_app insertion using obsolete v1 fails
        assertThatThrownBy(() -> attemptDirectAssetInsertWithPostedJournal(
                propertyA.getId(), "FA-OBS-1", v1.getId(), v1.getPolicyVersion(), "20000.00"
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("not the latest applicable policy");

        // H. Direct pms_app insertion using policy from wrong property fails
        PropertyAssetPolicyResponse propBPol = approveStandardPolicy(propertyB.getId());
        assertThatThrownBy(() -> attemptDirectAssetInsertWithPostedJournal(
                propertyA.getId(), "FA-XPROP-1", propBPol.getId(), propBPol.getPolicyVersion(), "20000.00"
        )).isInstanceOf(DataAccessException.class);

        // F. UNVERIFIED tax basis fails via direct SQL
        PropertyAssetPolicyResponse unverifiedTaxPol = fixedAssetService.approveAssetPolicy(
                propertyA.getId(), "KEY-UNVER-TAX",
                buildPolicyRequest(AssetCapitalizationStatus.APPROVED, AssetTaxBasisStatus.UNVERIFIED)
        );
        assertThatThrownBy(() -> attemptDirectAssetInsertWithPostedJournal(
                propertyA.getId(), "FA-UNVER-1", unverifiedTaxPol.getId(), unverifiedTaxPol.getPolicyVersion(), "20000.00"
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("not approved for gross asset capitalization");

        // G. INPUT_TAX_SPLIT_REQUIRED fails via direct SQL
        PropertyAssetPolicyResponse splitTaxPol = fixedAssetService.approveAssetPolicy(
                propertyA.getId(), "KEY-SPLIT-TAX",
                buildPolicyRequest(AssetCapitalizationStatus.APPROVED, AssetTaxBasisStatus.INPUT_TAX_SPLIT_REQUIRED)
        );
        assertThatThrownBy(() -> attemptDirectAssetInsertWithPostedJournal(
                propertyA.getId(), "FA-SPLIT-1", splitTaxPol.getId(), splitTaxPol.getPolicyVersion(), "20000.00"
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("not approved for gross asset capitalization");

        // Restore an approved v5 policy on propertyA, then enable tax / set tax_id_number directly in DB
        PropertyAssetPolicyResponse v5 = approveStandardPolicy(propertyA.getId());
        JdbcTemplate admin = createAdminJdbcTemplate();

        // D. is_tax_enabled = TRUE blocks direct acquisition
        admin.update("UPDATE property_financial_settings SET is_tax_enabled = TRUE WHERE property_id = ?", propertyA.getId());
        assertThatThrownBy(() -> attemptDirectAssetInsertWithPostedJournal(
                propertyA.getId(), "FA-TAXON-1", v5.getId(), v5.getPolicyVersion(), "20000.00"
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("Tax calculation is enabled");

        // E. Non-blank tax_id_number (with is_tax_enabled = FALSE) blocks direct acquisition
        admin.update("UPDATE property_financial_settings SET is_tax_enabled = FALSE, tax_id_number = '05ABCDE1234F1Z5' WHERE property_id = ?", propertyA.getId());
        assertThatThrownBy(() -> attemptDirectAssetInsertWithPostedJournal(
                propertyA.getId(), "FA-TAXID-1", v5.getId(), v5.getPolicyVersion(), "20000.00"
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("tax_id_number is registered");
    }

    private void attemptDirectAssetInsertWithPostedJournal(
            UUID propertyId,
            String assetCode,
            UUID policyId,
            Integer policyVersion,
            String amountStr
    ) {
        UUID assetAcctId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1510'", UUID.class, propertyId);
        UUID cashAcctId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, propertyId);
        UUID periodId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' LIMIT 1", UUID.class, propertyId);
        UUID assetId = UUID.randomUUID();
        UUID journalId = UUID.randomUUID();
        BigDecimal amount = new BigDecimal(amountStr);

        appJdbcTemplate.update("""
                INSERT INTO finance_journal_entries (
                    id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date,
                    entry_type, source_type, source_id, description, currency, total_amount, status, created_by
                ) VALUES (?, ?, ?, ?, ?, ?, 'STANDARD', 'FIXED_ASSET_ACQUISITION', ?, 'Direct SQL test', 'INR', 0.00, 'DRAFT', 'test')
                """, journalId, propertyId, "JRN-" + assetCode, periodId, Date.valueOf(today), Date.valueOf(today), assetId);
        appJdbcTemplate.update("""
                INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount)
                VALUES (?, ?, ?, 1, ?, ?, 0.00), (?, ?, ?, 2, ?, 0.00, ?)
                """, UUID.randomUUID(), propertyId, journalId, assetAcctId, amount,
                UUID.randomUUID(), propertyId, journalId, cashAcctId, amount);
        appJdbcTemplate.execute("SELECT fn_post_journal_entry('" + journalId + "'::UUID, 'test')");
        appJdbcTemplate.update("""
                INSERT INTO fixed_assets (
                    id, property_id, asset_code, asset_name, asset_category, description,
                    acquisition_method, acquisition_date, in_service_date, accounting_date,
                    acquisition_cost, salvage_value, useful_life_months, depreciation_method, currency,
                    policy_id, policy_version, asset_account_id, payment_account_id, journal_entry_id,
                    status, verification_mode, external_reference, evidence_reference, verification_notes,
                    verified_at, verified_by, posted_at, created_by, operational_status,
                    idempotency_key, request_fingerprint
                ) VALUES (
                    ?, ?, ?, 'Direct SQL Asset', 'FURNITURE_AND_FIXTURES', 'Direct SQL test',
                    'CASH_PURCHASE', ?, ?, ?, ?, 0.00, 120, 'STRAIGHT_LINE', 'INR',
                    ?, ?, ?, ?, ?, 'POSTED', 'PHYSICAL_CASH_ACKNOWLEDGED', 'CASH', 'INV-DIR', 'Notes',
                    CURRENT_TIMESTAMP, 'test', CURRENT_TIMESTAMP, 'test', 'IN_SERVICE', ?, ?
                )
                """, assetId, propertyId, assetCode, Date.valueOf(today), Date.valueOf(today), Date.valueOf(today),
                amount, policyId, policyVersion, assetAcctId, cashAcctId, journalId, "KEY-" + assetCode, "FP-" + assetCode);
    }

    private PropertyAssetPolicyResponse approveStandardPolicy(UUID propertyId) {
        return fixedAssetService.approveAssetPolicy(
                propertyId,
                "KEY-STD-POL-" + UUID.randomUUID(),
                buildPolicyRequest(AssetCapitalizationStatus.APPROVED, AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED)
        );
    }

    private PropertyAssetPolicyCreateRequest buildPolicyRequest(
            AssetCapitalizationStatus capStatus,
            AssetTaxBasisStatus taxStatus
    ) {
        Map<FixedAssetCategory, Integer> lives = new EnumMap<>(FixedAssetCategory.class);
        lives.put(FixedAssetCategory.FURNITURE_AND_FIXTURES, 120);
        lives.put(FixedAssetCategory.BEDS_AND_MATTRESSES, 60);
        lives.put(FixedAssetCategory.AIR_CONDITIONERS, 60);
        lives.put(FixedAssetCategory.WASHING_MACHINES, 60);
        lives.put(FixedAssetCategory.REFRIGERATORS, 60);
        lives.put(FixedAssetCategory.KITCHEN_EQUIPMENT, 60);
        lives.put(FixedAssetCategory.COMPUTERS_AND_IT, 36);
        lives.put(FixedAssetCategory.OTHER_EQUIPMENT, 60);

        PropertyAssetPolicyCreateRequest req = new PropertyAssetPolicyCreateRequest();
        req.setCapitalizationStatus(capStatus);
        req.setTaxBasisStatus(taxStatus);
        req.setCapitalizationThresholdAmount(new BigDecimal("5000.00"));
        req.setCapitalizationRuleSummary("Capitalize durable property assets >= 5000 INR with useful life > 12 months");
        req.setRepairsVsCapitalPolicy("Routine maintenance expensed in V20; new assets or replacements capitalized in V22");
        req.setInServiceDatePolicy("Depreciation starts from in-service date (installed & ready for guest/staff use)");
        req.setSalvageValuePolicy("Zero residual value unless documented manufacturer buyback applies");
        req.setDefaultDepreciationMethod(AssetDepreciationMethod.STRAIGHT_LINE);
        req.setCategoryUsefulLivesMonths(lives);
        req.setSupportingPolicyReference("LV-FIN-POL-2026-V1");
        req.setEffectiveDate(today);
        return req;
    }

    private FixedAssetCreateRequest cashAssetRequest(String name, FixedAssetCategory category, String cost) {
        FixedAssetCreateRequest req = new FixedAssetCreateRequest();
        req.setAssetName(name);
        req.setAssetCategory(category);
        req.setDescription("Cash purchase of " + name);
        req.setAcquisitionMethod(FixedAssetAcquisitionMethod.CASH_PURCHASE);
        req.setAcquisitionCost(new BigDecimal(cost));
        req.setSalvageValue(BigDecimal.ZERO);
        req.setCurrency("INR");
        req.setEvidenceReference("INV-" + UUID.randomUUID().toString().substring(0, 8));
        req.setCashDisbursementAcknowledged(true);
        req.setVerificationNotes("Signed cash voucher verified by property manager");
        return req;
    }

    private FixedAssetCreateRequest bankAssetRequest(String name, FixedAssetCategory category, String cost, String externalRef) {
        FixedAssetCreateRequest req = new FixedAssetCreateRequest();
        req.setAssetName(name);
        req.setAssetCategory(category);
        req.setDescription("Bank purchase of " + name);
        req.setAcquisitionMethod(FixedAssetAcquisitionMethod.BANK_PURCHASE);
        req.setAcquisitionCost(new BigDecimal(cost));
        req.setSalvageValue(BigDecimal.ZERO);
        req.setCurrency("INR");
        req.setExternalReference(externalRef);
        req.setEvidenceReference("INV-" + UUID.randomUUID().toString().substring(0, 8));
        req.setBankDebitVerified(true);
        req.setVerificationNotes("Confirmed bank debit on operating bank statement");
        return req;
    }

    private void assertJournalLines(UUID journalEntryId, String expectedDebitCode, String expectedCreditCode, String expectedAmount) {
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
        assertThat((BigDecimal) lines.get(0).get("credit_amount")).isEqualByComparingTo("0.00");
        assertThat(lines.get(1).get("account_code")).isEqualTo(expectedCreditCode);
        assertThat((BigDecimal) lines.get(1).get("debit_amount")).isEqualByComparingTo("0.00");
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

    private UUID createRoomFixture(UUID propertyId, String roomNumber) {
        UUID roomTypeId = UUID.randomUUID();
        UUID roomId = UUID.randomUUID();
        JdbcTemplate admin = createAdminJdbcTemplate();
        admin.update("""
                INSERT INTO room_types (id, property_id, code, name, category, base_occupancy, max_occupancy)
                VALUES (?, ?, ?, 'Deluxe Suite', 'HOMESTAY', 1, 2)
                """, roomTypeId, propertyId, "RT-" + roomNumber);
        admin.update("""
                INSERT INTO rooms (id, property_id, room_type_id, room_number, floor, is_active)
                VALUES (?, ?, ?, ?, '1', TRUE)
                """, roomId, propertyId, roomTypeId, roomNumber);
        return roomId;
    }

    private void initializePropertyFinances(UUID propertyId) {
        LocalDate monthStart = today.withDayOfMonth(1);
        createAdminJdbcTemplate().execute(
                "SELECT fn_initialize_property_finances('" + propertyId + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + monthStart + "'::DATE)"
        );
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
