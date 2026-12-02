package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FinanceVendorCreateRequest;
import com.homestay.pms_backend.dto.request.OperatingExpenseCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceVendorResponse;
import com.homestay.pms_backend.dto.response.OperatingExpenseResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.ExpenseSettlementStatus;
import com.homestay.pms_backend.enums.OperatingExpenseCategory;
import com.homestay.pms_backend.enums.OperatingExpenseStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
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
@DisplayName("Step 3.4.3.13B.8A: V20 Operating Expenses and Unpaid Vendor Bills Integration Tests")
class OperatingExpenseIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private OperatingExpenseService operatingExpenseService;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private JdbcTemplate appJdbcTemplate;

    private Property propertyA;
    private Property propertyB;
    private LocalDate today;
    private final List<UUID> createdPropertyIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        today = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        propertyA = createProperty("La Vivante Homestay " + UUID.randomUUID().toString().substring(0, 6), "LV-" + UUID.randomUUID().toString().substring(0, 6));
        propertyB = createProperty("El Hogar Heritage " + UUID.randomUUID().toString().substring(0, 6), "EH-" + UUID.randomUUID().toString().substring(0, 6));

        initializePropertyFinances(propertyA.getId(), "GROSS_EXPENSE_ONLY");
        initializePropertyFinances(propertyB.getId(), "GROSS_EXPENSE_ONLY");

        setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        JdbcTemplate admin = createAdminJdbcTemplate();
        admin.execute("TRUNCATE TABLE operating_expenses, finance_vendors CASCADE");
        admin.execute("TRUNCATE TABLE api_idempotency_keys CASCADE");
        admin.execute("TRUNCATE TABLE finance_audit_events, finance_journal_lines, finance_journal_entries CASCADE");
        admin.execute("TRUNCATE TABLE finance_accounting_periods, finance_accounts, property_financial_settings CASCADE");
        for (UUID propId : createdPropertyIds) {
            try {
                admin.update("DELETE FROM properties WHERE id = ?", propId);
            } catch (Exception ignored) {
            }
        }
        createdPropertyIds.clear();
    }

    @Test
    @DisplayName("A & B. Vendor registration and multiple vendors with identical names distinguished by UUID")
    void testAB_VendorRegistrationAndNamesakes() {
        FinanceVendorResponse v1 = registerVendorFixture(propertyA.getId(), "Himalayan Linen Co");
        FinanceVendorResponse v2 = registerVendorFixture(propertyA.getId(), "Himalayan Linen Co");

        assertThat(v1.getId()).isNotEqualTo(v2.getId());
        assertThat(v1.getPropertyId()).isEqualTo(propertyA.getId());
        assertThat(v1.isActive()).isTrue();

        List<FinanceVendorResponse> vendors = operatingExpenseService.getVendorsForProperty(propertyA.getId());
        assertThat(vendors).hasSize(2);
    }

    @Test
    @DisplayName("C. Cross-property vendor rejected")
    void testC_CrossPropertyVendorRejected() {
        FinanceVendorResponse vendorB = registerVendorFixture(propertyB.getId(), "Vendor B");
        OperatingExpenseCreateRequest req = unpaidBillRequest(vendorB.getId(), OperatingExpenseCategory.UTILITIES, "1500.00", "INV-B-1", "Electricity bill");

        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-C", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not belong to the target property");
    }

    @Test
    @DisplayName("D & G & H. Cash-paid operating expense debits 5xxx and credits 1010")
    void testDGH_CashPaidExpense() {
        OperatingExpenseCreateRequest req = cashExpenseRequest(null, OperatingExpenseCategory.CLEANING_SUPPLIES, "1250.00", "Floor disinfectant & mops");
        OperatingExpenseResponse resp = operatingExpenseService.recordExpense(propertyA.getId(), "KEY-D", req);

        assertThat(resp.getStatus()).isEqualTo(OperatingExpenseStatus.POSTED);
        assertThat(resp.getPaymentType()).isEqualTo(ExpensePaymentType.CASH_PAID);
        assertThat(resp.getSettlementStatus()).isEqualTo(ExpenseSettlementStatus.PAID);
        assertThat(resp.getExpenseAccountCode()).isEqualTo("5010");
        assertThat(resp.getCreditAccountCode()).isEqualTo("1010");
        assertThat(resp.getAmount()).isEqualByComparingTo("1250.00");

        assertJournalLines(resp.getJournalEntryId(), "5010", "1010", "1250.00");
    }

    @Test
    @DisplayName("E & G & I. Bank-paid operating expense debits 5xxx and credits 1020")
    void testEGI_BankPaidExpense() {
        FinanceVendorResponse vendor = registerVendorFixture(propertyA.getId(), "Airtel Fiber");
        OperatingExpenseCreateRequest req = bankExpenseRequest(vendor.getId(), OperatingExpenseCategory.UTILITIES, "2999.00", "Monthly broadband bill");
        OperatingExpenseResponse resp = operatingExpenseService.recordExpense(propertyA.getId(), "KEY-E", req);

        assertThat(resp.getStatus()).isEqualTo(OperatingExpenseStatus.POSTED);
        assertThat(resp.getPaymentType()).isEqualTo(ExpensePaymentType.BANK_PAID);
        assertThat(resp.getSettlementStatus()).isEqualTo(ExpenseSettlementStatus.PAID);
        assertThat(resp.getExpenseAccountCode()).isEqualTo("5100");
        assertThat(resp.getCreditAccountCode()).isEqualTo("1020");

        assertJournalLines(resp.getJournalEntryId(), "5100", "1020", "2999.00");
    }

    @Test
    @DisplayName("F & J & K & L. Unpaid vendor bill debits 5xxx and credits 2010 AP without cash/bank movement")
    void testFJKL_UnpaidVendorBill() {
        FinanceVendorResponse vendor = registerVendorFixture(propertyA.getId(), "Himalayan Laundry");
        OperatingExpenseCreateRequest req = unpaidBillRequest(
                vendor.getId(), OperatingExpenseCategory.LAUNDRY_HOUSEKEEPING, "6800.00", "INV-HL-2026-01", "Linen washing batch"
        );

        OperatingExpenseResponse resp = operatingExpenseService.recordExpense(propertyA.getId(), "KEY-F", req);

        assertThat(resp.getStatus()).isEqualTo(OperatingExpenseStatus.POSTED);
        assertThat(resp.getPaymentType()).isEqualTo(ExpensePaymentType.VENDOR_BILL_UNPAID);
        assertThat(resp.getSettlementStatus()).isEqualTo(ExpenseSettlementStatus.UNPAID);
        assertThat(resp.getExpenseAccountCode()).isEqualTo("5250");
        assertThat(resp.getCreditAccountCode()).isEqualTo("2010");

        assertJournalLines(resp.getJournalEntryId(), "5250", "2010", "6800.00");

        // Verify zero cash (1010) or bank (1020) movement
        BigDecimal cashBankActivity = appJdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.debit_amount + jl.credit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE jl.property_id = ? AND a.account_code IN ('1010', '1020')
                """, BigDecimal.class, propertyA.getId());
        assertThat(cashBankActivity).isEqualByComparingTo("0.00");

        // Verify vendor summary reflects recognized expense and unpaid AP balance
        List<FinanceVendorResponse> vendors = operatingExpenseService.getVendorsForProperty(propertyA.getId());
        assertThat(vendors.get(0).getTotalExpensesRecognized()).isEqualByComparingTo("6800.00");
        assertThat(vendors.get(0).getTotalUnpaidBalance()).isEqualByComparingTo("6800.00");
    }

    @Test
    @DisplayName("N. Negative, zero, and unsupported currency rejected")
    void testN_InvalidAmountAndCurrencyRejected() {
        OperatingExpenseCreateRequest zero = cashExpenseRequest(null, OperatingExpenseCategory.GUEST_AMENITIES, "0.00", "Soap");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-N1", zero))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("strictly greater than 0.00");

        OperatingExpenseCreateRequest neg = cashExpenseRequest(null, OperatingExpenseCategory.GUEST_AMENITIES, "-100.00", "Soap");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-N2", neg))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("strictly greater than 0.00");

        OperatingExpenseCreateRequest usd = cashExpenseRequest(null, OperatingExpenseCategory.GUEST_AMENITIES, "100.00", "Soap");
        usd.setCurrency("USD");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-N3", usd))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Only INR is supported");
    }

    @Test
    @DisplayName("O & P. Closed accounting period and locked date rejected")
    void testOP_ClosedPeriodAndLockedDateRejected() {
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?",
                Date.valueOf(today), propertyA.getId()
        );
        OperatingExpenseCreateRequest lockedReq = cashExpenseRequest(null, OperatingExpenseCategory.UTILITIES, "500.00", "Water");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-LOCKED", lockedReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("locked accounting period");

        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = NULL WHERE property_id = ?",
                propertyA.getId()
        );
        createAdminJdbcTemplate().update(
                "UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP, closed_by = 'admin' WHERE property_id = ?",
                propertyA.getId()
        );
        OperatingExpenseCreateRequest closedReq = cashExpenseRequest(null, OperatingExpenseCategory.UTILITIES, "500.00", "Water");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-CLOSED", closedReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No OPEN accounting period");
    }

    @Test
    @DisplayName("Q & R. All 10 expense categories map to valid 5xxx accounts; inactive category rejected")
    void testQR_AllCategoriesAndInactiveCategoryRejected() {
        int idx = 0;
        for (OperatingExpenseCategory cat : OperatingExpenseCategory.values()) {
            OperatingExpenseResponse resp = operatingExpenseService.recordExpense(
                    propertyA.getId(),
                    "KEY-CAT-" + idx++,
                    cashExpenseRequest(null, cat, "100.00", "Valid expense for " + cat.name())
            );
            assertThat(resp.getExpenseAccountCode()).isEqualTo(cat.getAccountCode());
        }

        // Deactivate 5050 (Rent & Lease) and verify rejection
        createAdminJdbcTemplate().update(
                "UPDATE finance_accounts SET is_active = FALSE WHERE property_id = ? AND account_code = '5050'",
                propertyA.getId()
        );
        OperatingExpenseCreateRequest rentReq = cashExpenseRequest(null, OperatingExpenseCategory.RENT_LEASE, "15000.00", "Monthly rent");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-INACTIVE-CAT", rentReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Active posting account 5050 not found");
    }

    @Test
    @DisplayName("S. Duplicate vendor invoice rejected across payment types; null references allowed for direct expenses")
    void testS_DuplicateVendorInvoiceRejected() {
        FinanceVendorResponse vendor = registerVendorFixture(propertyA.getId(), "Uttarakhand Power");
        operatingExpenseService.recordExpense(
                propertyA.getId(), "KEY-INV-1",
                unpaidBillRequest(vendor.getId(), OperatingExpenseCategory.UTILITIES, "4200.00", "UPCL-AUG-001", "August electricity")
        );

        // Same vendor, same invoice under BANK_PAID with different key -> rejected
        OperatingExpenseCreateRequest dupBankInv = bankExpenseRequest(
                vendor.getId(), OperatingExpenseCategory.UTILITIES, "4200.00", "Duplicate bank payment"
        );
        dupBankInv.setVendorInvoiceNumber(" upcl-aug-001 ");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-INV-2", dupBankInv))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("already been posted");

        // Null invoice references for two separate direct CASH_PAID expenses -> both allowed
        OperatingExpenseResponse direct1 = operatingExpenseService.recordExpense(
                propertyA.getId(), "KEY-DIRECT-1",
                cashExpenseRequest(vendor.getId(), OperatingExpenseCategory.UTILITIES, "300.00", "Meter fuse replacement")
        );
        OperatingExpenseResponse direct2 = operatingExpenseService.recordExpense(
                propertyA.getId(), "KEY-DIRECT-2",
                cashExpenseRequest(vendor.getId(), OperatingExpenseCategory.UTILITIES, "350.00", "Cable clip purchase")
        );
        assertThat(direct1.getId()).isNotEqualTo(direct2.getId());
    }

    @Test
    @DisplayName("T & U & V. Idempotency retry, conflicting payload rejection, and replay after HTTP cache cleanup")
    void testTUV_DurableIdempotency() {
        OperatingExpenseCreateRequest req = cashExpenseRequest(null, OperatingExpenseCategory.MARKETING_ADVERTISING, "3000.00", "Instagram boost");
        IdempotentResult<OperatingExpenseResponse> first = operatingExpenseService.recordExpenseIdempotent(propertyA.getId(), "KEY-TUV", req);
        assertThat(first.replayed()).isFalse();

        // Same key, same payload -> replay
        IdempotentResult<OperatingExpenseResponse> second = operatingExpenseService.recordExpenseIdempotent(propertyA.getId(), "KEY-TUV", req);
        assertThat(second.replayed()).isTrue();
        assertThat(second.data().getId()).isEqualTo(first.data().getId());

        // Same key, different amount -> conflict
        OperatingExpenseCreateRequest modified = cashExpenseRequest(null, OperatingExpenseCategory.MARKETING_ADVERTISING, "3500.00", "Instagram boost");
        assertThatThrownBy(() -> operatingExpenseService.recordExpenseIdempotent(propertyA.getId(), "KEY-TUV", modified))
                .isInstanceOf(IdempotencyConflictException.class);

        // Purge V13 HTTP idempotency table -> still replays from durable operating_expenses
        createAdminJdbcTemplate().update("DELETE FROM api_idempotency_keys WHERE idempotency_key = 'KEY-TUV'");
        IdempotentResult<OperatingExpenseResponse> afterPurge = operatingExpenseService.recordExpenseIdempotent(propertyA.getId(), "KEY-TUV", req);
        assertThat(afterPurge.replayed()).isTrue();
        assertThat(afterPurge.data().getId()).isEqualTo(first.data().getId());
    }

    @Test
    @DisplayName("W. Concurrent duplicate posting produces strictly one expense and one journal")
    void testW_ConcurrentDuplicatePosting() throws Exception {
        FinanceVendorResponse vendor = registerVendorFixture(propertyA.getId(), "Concurrent Vendor");
        OperatingExpenseCreateRequest req = unpaidBillRequest(vendor.getId(), OperatingExpenseCategory.MAINTENANCE_REPAIRS, "2500.00", "INV-CONC-1", "Plumbing repair");

        int threads = 4;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(threads);
        List<OperatingExpenseResponse> results = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                ready.countDown();
                try {
                    start.await();
                    setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
                    results.add(operatingExpenseService.recordExpense(propertyA.getId(), "KEY-CONC-W", req));
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    done.countDown();
                }
            });
        }
        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        done.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        Integer expCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM operating_expenses WHERE property_id = ? AND idempotency_key = 'KEY-CONC-W'",
                Integer.class, propertyA.getId()
        );
        Integer jeCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ? AND idempotency_key = 'KEY-CONC-W'",
                Integer.class, propertyA.getId()
        );
        assertThat(expCount).isEqualTo(1);
        assertThat(jeCount).isEqualTo(1);
        assertThat(results.size() + errors.size()).isEqualTo(4);
    }

    @Test
    @DisplayName("X. Posted expense and vendor immutability enforced at database level")
    void testX_DatabaseImmutability() {
        FinanceVendorResponse vendor = registerVendorFixture(propertyA.getId(), "Immutable Vendor");
        OperatingExpenseResponse resp = operatingExpenseService.recordExpense(
                propertyA.getId(), "KEY-X",
                bankExpenseRequest(vendor.getId(), OperatingExpenseCategory.OTA_PAYMENT_COMMISSIONS, "1800.00", "Booking.com fee")
        );

        JdbcTemplate admin = createAdminJdbcTemplate();

        assertThatThrownBy(() -> admin.update(
                "UPDATE operating_expenses SET amount = 999.00 WHERE id = ?", resp.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> admin.update(
                "DELETE FROM operating_expenses WHERE id = ?", resp.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> admin.update(
                "UPDATE finance_vendors SET vendor_name = 'Altered Vendor' WHERE id = ?", vendor.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> admin.update(
                "DELETE FROM finance_vendors WHERE id = ?", vendor.getId()
        )).isInstanceOf(DataAccessException.class);
    }

    @Test
    @DisplayName("Y. Full transaction rollback leaves zero orphan expense or journal rows")
    void testY_FullTransactionRollback() {
        createAdminJdbcTemplate().update(
                "UPDATE finance_accounts SET is_active = FALSE WHERE property_id = ? AND account_code = '1010'",
                propertyA.getId()
        );

        OperatingExpenseCreateRequest req = cashExpenseRequest(null, OperatingExpenseCategory.CLEANING_SUPPLIES, "900.00", "Detergent");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-Y", req))
                .isInstanceOf(BusinessValidationException.class);

        Integer expCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM operating_expenses WHERE property_id = ?", Integer.class, propertyA.getId()
        );
        Integer jeCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?", Integer.class, propertyA.getId()
        );
        assertThat(expCount).isZero();
        assertThat(jeCount).isZero();
    }

    @Test
    @DisplayName("Z. Tax policy fails closed when UNVERIFIED, INPUT_GST_REQUIRES_SPLIT, or tax enabled")
    void testZ_TaxPolicyFailClosed() {
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET expense_tax_policy = 'UNVERIFIED' WHERE property_id = ?",
                propertyA.getId()
        );
        OperatingExpenseCreateRequest req1 = cashExpenseRequest(null, OperatingExpenseCategory.CLEANING_SUPPLIES, "500.00", "Broom");
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-Z1", req1))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("UNVERIFIED");

        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET expense_tax_policy = 'INPUT_GST_REQUIRES_SPLIT' WHERE property_id = ?",
                propertyA.getId()
        );
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-Z1B", req1))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("INPUT_GST_REQUIRES_SPLIT");

        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET expense_tax_policy = 'GROSS_EXPENSE_ONLY', is_tax_enabled = TRUE WHERE property_id = ?",
                propertyA.getId()
        );
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-Z2", req1))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("no automated GST input-tax-credit engine");
    }

    @Test
    @DisplayName("AA. Capitalization classification: asset purchases rejected, ambiguous items require decision, high-value operating expenses allowed")
    void testAA_CapitalizablePurchaseProtection() {
        // 1. Explicit asset acquisition rejected outright
        OperatingExpenseCreateRequest acPurchase = bankExpenseRequest(
                null, OperatingExpenseCategory.MAINTENANCE_REPAIRS, "42000.00", "Purchase new Split Air Conditioner for Suite 101"
        );
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-AA1", acPurchase))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Potential capitalizable asset acquisition");

        // 2. Ambiguous asset-related expense without rationale/attestation rejected
        OperatingExpenseCreateRequest ambiguous = bankExpenseRequest(
                null, OperatingExpenseCategory.MAINTENANCE_REPAIRS, "2500.00", "Air conditioner gas refill & servicing"
        );
        assertThatThrownBy(() -> operatingExpenseService.recordExpense(propertyA.getId(), "KEY-AA2", ambiguous))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Explicit non-capitalization authorization");

        // 3. Authorized non-capital repair with rationale succeeds and records decision & actor
        ambiguous.setNonCapitalExpenseConfirmed(true);
        ambiguous.setClassificationRationale("Routine annual AC gas top-up and filter cleaning, not a capital asset addition");
        OperatingExpenseResponse repairResp = operatingExpenseService.recordExpense(propertyA.getId(), "KEY-AA3", ambiguous);
        assertThat(repairResp.getClassificationDecision()).isEqualTo("AUTHORIZED_NON_CAPITAL_REPAIR_OR_CONSUMABLE");
        assertThat(repairResp.getClassificationRationale()).contains("Routine annual AC gas top-up");
        assertThat(repairResp.getClassifiedBy()).isNotBlank();

        // 4. Legitimate high-value operating expense (e.g. 45,000 INR roof waterproofing) succeeds without arbitrary threshold block
        OperatingExpenseCreateRequest highValueRepair = bankExpenseRequest(
                null, OperatingExpenseCategory.MAINTENANCE_REPAIRS, "45000.00", "Annual terrace waterproofing and structural sealing"
        );
        OperatingExpenseResponse highValueResp = operatingExpenseService.recordExpense(propertyA.getId(), "KEY-AA4", highValueRepair);
        assertThat(highValueResp.getStatus()).isEqualTo(OperatingExpenseStatus.POSTED);
        assertThat(highValueResp.getClassificationDecision()).isEqualTo("STANDARD_OPERATING_EXPENSE");
    }

    @Test
    @DisplayName("AB. Initialization function preserves SECURITY DEFINER, revokes PUBLIC, and is idempotent across existing & future properties")
    void testAB_InitializationFunctionAndPrivileges() {
        Map<String, Object> fnMeta = appJdbcTemplate.queryForMap("""
                SELECT prosecdef, proconfig,
                       has_function_privilege('pms_app', oid, 'EXECUTE') AS pms_app_can_exec
                FROM pg_proc
                WHERE proname = 'fn_initialize_property_finances'
                """);
        assertThat(fnMeta.get("prosecdef")).isEqualTo(true);
        assertThat(fnMeta.get("pms_app_can_exec")).isEqualTo(false);

        // Repeated initialization on propertyA is idempotent and does not duplicate accounts
        Integer beforeCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_accounts WHERE property_id = ?", Integer.class, propertyA.getId()
        );
        assertThat(beforeCount).isGreaterThanOrEqualTo(26);

        LocalDate monthStart = today.withDayOfMonth(1);
        createAdminJdbcTemplate().execute(
                "SELECT fn_initialize_property_finances('" + propertyA.getId() + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + monthStart + "'::DATE)"
        );
        Integer afterCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_accounts WHERE property_id = ?", Integer.class, propertyA.getId()
        );
        assertThat(afterCount).isEqualTo(beforeCount);
    }

    private FinanceVendorResponse registerVendorFixture(UUID propId, String name) {
        FinanceVendorCreateRequest req = new FinanceVendorCreateRequest();
        req.setVendorName(name);
        req.setContactEmail("billing@example.com");
        return operatingExpenseService.registerVendor(propId, req);
    }

    private OperatingExpenseCreateRequest cashExpenseRequest(UUID vendorId, OperatingExpenseCategory cat, String amount, String desc) {
        OperatingExpenseCreateRequest req = new OperatingExpenseCreateRequest();
        req.setVendorId(vendorId);
        req.setExpenseCategory(cat);
        req.setPaymentType(ExpensePaymentType.CASH_PAID);
        req.setAmount(new BigDecimal(amount));
        req.setCurrency("INR");
        req.setDescription(desc);
        req.setEvidenceReference("CASH-VOUCHER-001");
        return req;
    }

    private OperatingExpenseCreateRequest bankExpenseRequest(UUID vendorId, OperatingExpenseCategory cat, String amount, String desc) {
        OperatingExpenseCreateRequest req = new OperatingExpenseCreateRequest();
        req.setVendorId(vendorId);
        req.setExpenseCategory(cat);
        req.setPaymentType(ExpensePaymentType.BANK_PAID);
        req.setAmount(new BigDecimal(amount));
        req.setCurrency("INR");
        req.setDescription(desc);
        req.setEvidenceReference("UTR-BANK-778899");
        return req;
    }

    private OperatingExpenseCreateRequest unpaidBillRequest(
            UUID vendorId, OperatingExpenseCategory cat, String amount, String invoiceNo, String desc
    ) {
        OperatingExpenseCreateRequest req = new OperatingExpenseCreateRequest();
        req.setVendorId(vendorId);
        req.setExpenseCategory(cat);
        req.setPaymentType(ExpensePaymentType.VENDOR_BILL_UNPAID);
        req.setVendorInvoiceNumber(invoiceNo);
        req.setAmount(new BigDecimal(amount));
        req.setCurrency("INR");
        req.setDescription(desc);
        req.setEvidenceReference("BILL-SCAN-" + invoiceNo);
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

    private void initializePropertyFinances(UUID propertyId, String expenseTaxPolicy) {
        LocalDate monthStart = today.withDayOfMonth(1);
        JdbcTemplate admin = createAdminJdbcTemplate();
        admin.execute(
                "SELECT fn_initialize_property_finances('" + propertyId + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + monthStart + "'::DATE)"
        );
        admin.update(
                "UPDATE property_financial_settings SET expense_tax_policy = ? WHERE property_id = ?",
                expenseTaxPolicy, propertyId
        );
    }

    private void setupSecurityContext(UUID staffId, String email) {
        AuthenticatedStaffPrincipal principal = new AuthenticatedStaffPrincipal(staffId, email, "Owner", "Admin");
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        SecurityContextHolder.setContext(context);
    }

    private JdbcTemplate createAdminJdbcTemplate() {
        DriverManagerDataSource adminDs = new DriverManagerDataSource();
        adminDs.setDriverClassName("org.postgresql.Driver");
        adminDs.setUrl(environment.getProperty("TEST_FLYWAY_URL", "jdbc:postgresql://localhost:5433/v7_disposable_db"));
        adminDs.setUsername(environment.getProperty("TEST_FLYWAY_USER", "pms_admin"));
        adminDs.setPassword(environment.getProperty("TEST_FLYWAY_PASSWORD", "disposable_pass"));
        return new JdbcTemplate(adminDs);
    }
}
