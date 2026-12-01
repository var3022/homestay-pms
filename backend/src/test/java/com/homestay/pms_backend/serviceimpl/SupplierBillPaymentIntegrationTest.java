package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FinanceVendorCreateRequest;
import com.homestay.pms_backend.dto.request.OperatingExpenseCreateRequest;
import com.homestay.pms_backend.dto.request.SupplierBillPaymentCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceVendorResponse;
import com.homestay.pms_backend.dto.response.OperatingExpenseResponse;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentResponse;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentSummaryResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.DerivedBillPaymentStatus;
import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.ExpenseSettlementStatus;
import com.homestay.pms_backend.enums.OperatingExpenseCategory;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.enums.SupplierPaymentMethod;
import com.homestay.pms_backend.enums.SupplierPaymentStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.service.OperatingExpenseService;
import com.homestay.pms_backend.service.SupplierBillPaymentService;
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
@DisplayName("Step 3.4.3.13B.9A: V21 Supplier Bill Payments Integration Tests")
class SupplierBillPaymentIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private OperatingExpenseService operatingExpenseService;

    @Autowired
    private SupplierBillPaymentService paymentService;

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

        initializePropertyFinances(propertyA.getId());
        initializePropertyFinances(propertyB.getId());

        setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        JdbcTemplate admin = createAdminJdbcTemplate();
        admin.execute("TRUNCATE TABLE supplier_bill_payments, operating_expenses, finance_vendors CASCADE");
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
    @DisplayName("A & P & Q & S & AB. Cash payment debits 2010 AP and credits 1010 Cash without re-recognizing expense")
    void testAPQSAB_CashPayment() {
        OperatingExpenseResponse bill = createUnpaidBillFixture(propertyA.getId(), "Uttarakhand Power", "5000.00", "INV-CASH-1");

        SupplierBillPaymentResponse pay = paymentService.recordPayment(
                propertyA.getId(), bill.getId(), "KEY-PAY-A", cashPaymentRequest("5000.00")
        );

        assertThat(pay.getStatus()).isEqualTo(SupplierPaymentStatus.POSTED);
        assertThat(pay.getPaymentMethod()).isEqualTo(SupplierPaymentMethod.CASH_PAYMENT);
        assertThat(pay.getVerificationMode()).isEqualTo(PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED);
        assertThat(pay.getDebitAccountCode()).isEqualTo("2010");
        assertThat(pay.getCreditAccountCode()).isEqualTo("1010");
        assertThat(pay.getAmount()).isEqualByComparingTo("5000.00");

        assertJournalLines(pay.getJournalEntryId(), "2010", "1010", "5000.00");

        // Verify expense account 5100 was debited only once (5000.00, not 10000.00)
        BigDecimal totalExpenseDebit = appJdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.debit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE jl.property_id = ? AND a.account_code = '5100'
                """, BigDecimal.class, propertyA.getId());
        assertThat(totalExpenseDebit).isEqualByComparingTo("5000.00");

        // Verify V20 operating_expenses row remains immutable (settlement_status still UNPAID)
        String v20Settlement = appJdbcTemplate.queryForObject(
                "SELECT settlement_status FROM operating_expenses WHERE id = ?", String.class, bill.getId()
        );
        assertThat(v20Settlement).isEqualTo(ExpenseSettlementStatus.UNPAID.name());

        // Verify finance_audit_events created
        Integer auditCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_type = 'SUPPLIER_BILL_PAYMENT' AND aggregate_id = ? AND event_type = 'SUPPLIER_BILL_PAYMENT_POSTED'",
                Integer.class, pay.getId()
        );
        assertThat(auditCount).isEqualTo(1);
    }

    @Test
    @DisplayName("B & P & R. Bank payment debits 2010 AP and credits 1020 Bank with MANUAL_STAFF_ATTESTATION")
    void testBPR_BankPayment() {
        OperatingExpenseResponse bill = createUnpaidBillFixture(propertyA.getId(), "Himalayan Laundry", "8000.00", "INV-BANK-1");

        SupplierBillPaymentResponse pay = paymentService.recordPayment(
                propertyA.getId(), bill.getId(), "KEY-PAY-B", bankPaymentRequest("8000.00", "NEFT-PAY-101")
        );

        assertThat(pay.getPaymentMethod()).isEqualTo(SupplierPaymentMethod.BANK_PAYMENT);
        assertThat(pay.getVerificationMode()).isEqualTo(PaymentVerificationMode.MANUAL_STAFF_ATTESTATION);
        assertThat(pay.getExternalReference()).isEqualTo("NEFT-PAY-101");
        assertThat(pay.getDebitAccountCode()).isEqualTo("2010");
        assertThat(pay.getCreditAccountCode()).isEqualTo("1020");

        assertJournalLines(pay.getJournalEntryId(), "2010", "1020", "8000.00");
    }

    @Test
    @DisplayName("C & D & E & F & G & T. Partial payments, full settlement, overpayment & post-settlement rejection, and summary")
    void testCDEFGT_PartialFullOverpaymentAndSummary() {
        OperatingExpenseResponse bill = createUnpaidBillFixture(propertyA.getId(), "Linen Vendor", "10000.00", "INV-PART-1");

        // Initial summary: UNPAID
        SupplierBillPaymentSummaryResponse s0 = paymentService.getPaymentSummaryForBill(propertyA.getId(), bill.getId());
        assertThat(s0.getOriginalBillAmount()).isEqualByComparingTo("10000.00");
        assertThat(s0.getTotalPostedPayments()).isEqualByComparingTo("0.00");
        assertThat(s0.getOutstandingPayable()).isEqualByComparingTo("10000.00");
        assertThat(s0.getDerivedPaymentStatus()).isEqualTo(DerivedBillPaymentStatus.UNPAID);
        assertThat(s0.getPaymentCount()).isZero();

        // First partial payment: 4000.00 -> PARTIALLY_PAID
        paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-P1", cashPaymentRequest("4000.00"));
        SupplierBillPaymentSummaryResponse s1 = paymentService.getPaymentSummaryForBill(propertyA.getId(), bill.getId());
        assertThat(s1.getTotalPostedPayments()).isEqualByComparingTo("4000.00");
        assertThat(s1.getOutstandingPayable()).isEqualByComparingTo("6000.00");
        assertThat(s1.getDerivedPaymentStatus()).isEqualTo(DerivedBillPaymentStatus.PARTIALLY_PAID);
        assertThat(s1.getPaymentCount()).isEqualTo(1);

        // Overpayment attempt (6000.01 > 6000.00) -> rejected
        assertThatThrownBy(() -> paymentService.recordPayment(
                propertyA.getId(), bill.getId(), "KEY-OVER", bankPaymentRequest("6000.01", "UTR-OVER")
        )).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("exceeds remaining outstanding payable");

        // Second partial payment settling remaining 6000.00 -> PAID
        paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-P2", bankPaymentRequest("6000.00", "UTR-FINAL"));
        SupplierBillPaymentSummaryResponse s2 = paymentService.getPaymentSummaryForBill(propertyA.getId(), bill.getId());
        assertThat(s2.getTotalPostedPayments()).isEqualByComparingTo("10000.00");
        assertThat(s2.getOutstandingPayable()).isEqualByComparingTo("0.00");
        assertThat(s2.getDerivedPaymentStatus()).isEqualTo(DerivedBillPaymentStatus.PAID);
        assertThat(s2.getPaymentCount()).isEqualTo(2);

        // Further payment after full settlement -> rejected
        assertThatThrownBy(() -> paymentService.recordPayment(
                propertyA.getId(), bill.getId(), "KEY-AFTER", cashPaymentRequest("1.00")
        )).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("already fully paid");
    }

    @Test
    @DisplayName("H & I & J. Direct-paid expense and cross-property bill rejected; tax policy does not block paying posted bill")
    void testHIJ_EligibilityAndTaxPolicyIndependence() {
        // Direct CASH_PAID expense cannot receive supplier payment
        OperatingExpenseCreateRequest directReq = new OperatingExpenseCreateRequest();
        directReq.setExpenseCategory(OperatingExpenseCategory.CLEANING_SUPPLIES);
        directReq.setPaymentType(ExpensePaymentType.CASH_PAID);
        directReq.setAmount(new BigDecimal("500.00"));
        directReq.setCurrency("INR");
        directReq.setDescription("Mop");
        directReq.setEvidenceReference("VOUCHER-1");
        OperatingExpenseResponse directExp = operatingExpenseService.recordExpense(propertyA.getId(), "KEY-DIRECT", directReq);

        assertThatThrownBy(() -> paymentService.recordPayment(
                propertyA.getId(), directExp.getId(), "KEY-PAY-DIRECT", cashPaymentRequest("500.00")
        )).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("only allowed for VENDOR_BILL_UNPAID");

        // Cross-property bill rejected
        OperatingExpenseResponse billB = createUnpaidBillFixture(propertyB.getId(), "Vendor B", "2000.00", "INV-B");
        assertThatThrownBy(() -> paymentService.recordPayment(
                propertyA.getId(), billB.getId(), "KEY-PAY-CROSS", cashPaymentRequest("2000.00")
        )).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not belong to the target property");

        // Flipping V20 expense_tax_policy back to UNVERIFIED does NOT block paying an already-posted bill
        OperatingExpenseResponse billA = createUnpaidBillFixture(propertyA.getId(), "Vendor A", "3000.00", "INV-A");
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET expense_tax_policy = 'UNVERIFIED' WHERE property_id = ?",
                propertyA.getId()
        );
        SupplierBillPaymentResponse paid = paymentService.recordPayment(
                propertyA.getId(), billA.getId(), "KEY-PAY-UNVERIFIED-TAX", cashPaymentRequest("3000.00")
        );
        assertThat(paid.getStatus()).isEqualTo(SupplierPaymentStatus.POSTED);
    }

    @Test
    @DisplayName("K & L & M. Invalid amount, sub-paisa precision, wrong currency, and future date rejected")
    void testKLM_AmountCurrencyAndDateValidation() {
        OperatingExpenseResponse bill = createUnpaidBillFixture(propertyA.getId(), "Vendor KLM", "5000.00", "INV-KLM");

        assertThatThrownBy(() -> paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-K1", cashPaymentRequest("0.00")))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("strictly greater than 0.00");

        assertThatThrownBy(() -> paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-K2", cashPaymentRequest("-50.00")))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("strictly greater than 0.00");

        assertThatThrownBy(() -> paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-K3", cashPaymentRequest("100.123")))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("must not exceed 2 decimal places");

        SupplierBillPaymentCreateRequest usd = cashPaymentRequest("100.00");
        usd.setCurrency("USD");
        assertThatThrownBy(() -> paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-L", usd))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Only INR is supported");

        SupplierBillPaymentCreateRequest future = cashPaymentRequest("100.00");
        future.setAccountingDate(today.plusDays(1));
        assertThatThrownBy(() -> paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-M", future))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Future-dated");
    }

    @Test
    @DisplayName("N & O. Closed accounting period and locked date rejected")
    void testNO_ClosedPeriodAndLockedDateRejected() {
        OperatingExpenseResponse bill = createUnpaidBillFixture(propertyA.getId(), "Vendor NO", "4000.00", "INV-NO");

        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?",
                Date.valueOf(today), propertyA.getId()
        );
        assertThatThrownBy(() -> paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-O", cashPaymentRequest("1000.00")))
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
        assertThatThrownBy(() -> paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-N", cashPaymentRequest("1000.00")))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No OPEN accounting period");
    }

    @Test
    @DisplayName("U & V & W. Durable idempotency replay, conflict, and replay after HTTP cache cleanup")
    void testUVW_DurableIdempotency() {
        OperatingExpenseResponse bill = createUnpaidBillFixture(propertyA.getId(), "Vendor UVW", "6000.00", "INV-UVW");
        SupplierBillPaymentCreateRequest req = bankPaymentRequest("2000.00", "UTR-UVW");

        IdempotentResult<SupplierBillPaymentResponse> first =
                paymentService.recordPaymentIdempotent(propertyA.getId(), bill.getId(), "KEY-UVW", req);
        assertThat(first.replayed()).isFalse();

        IdempotentResult<SupplierBillPaymentResponse> second =
                paymentService.recordPaymentIdempotent(propertyA.getId(), bill.getId(), "KEY-UVW", req);
        assertThat(second.replayed()).isTrue();
        assertThat(second.data().getId()).isEqualTo(first.data().getId());

        SupplierBillPaymentCreateRequest conflict = bankPaymentRequest("2500.00", "UTR-UVW");
        assertThatThrownBy(() -> paymentService.recordPaymentIdempotent(propertyA.getId(), bill.getId(), "KEY-UVW", conflict))
                .isInstanceOf(IdempotencyConflictException.class);

        createAdminJdbcTemplate().update("DELETE FROM api_idempotency_keys WHERE idempotency_key = 'KEY-UVW'");
        IdempotentResult<SupplierBillPaymentResponse> afterPurge =
                paymentService.recordPaymentIdempotent(propertyA.getId(), bill.getId(), "KEY-UVW", req);
        assertThat(afterPurge.replayed()).isTrue();
        assertThat(afterPurge.data().getId()).isEqualTo(first.data().getId());
    }

    @Test
    @DisplayName("X & Y. Concurrent identical payments create one record; concurrent different payments cannot overpay bill")
    void testXY_ConcurrencyAndOverpaymentPrevention() throws Exception {
        OperatingExpenseResponse bill1 = createUnpaidBillFixture(propertyA.getId(), "Conc Vendor 1", "5000.00", "INV-CONC-1");

        // 1. Concurrent identical requests (6 threads)
        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch ready1 = new CountDownLatch(threads);
        CountDownLatch start1 = new CountDownLatch(1);
        CountDownLatch done1 = new CountDownLatch(threads);
        List<SupplierBillPaymentResponse> dupResults = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> dupErrors = Collections.synchronizedList(new ArrayList<>());

        SupplierBillPaymentCreateRequest dupReq = cashPaymentRequest("2000.00");
        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                ready1.countDown();
                try {
                    start1.await();
                    setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
                    dupResults.add(paymentService.recordPayment(propertyA.getId(), bill1.getId(), "KEY-CONC-X", dupReq));
                } catch (Throwable t) {
                    dupErrors.add(t);
                } finally {
                    done1.countDown();
                }
            });
        }
        ready1.await(5, TimeUnit.SECONDS);
        start1.countDown();
        done1.await(15, TimeUnit.SECONDS);

        Integer payCount1 = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM supplier_bill_payments WHERE operating_expense_id = ?", Integer.class, bill1.getId()
        );
        assertThat(payCount1).isEqualTo(1);
        assertThat(dupResults.size() + dupErrors.size()).isEqualTo(threads);

        // 2. Two concurrent different payments of 3000.00 each against a 5000.00 bill -> strictly 1 succeeds, 1 fails
        OperatingExpenseResponse bill2 = createUnpaidBillFixture(propertyA.getId(), "Conc Vendor 2", "5000.00", "INV-CONC-2");
        CountDownLatch ready2 = new CountDownLatch(2);
        CountDownLatch start2 = new CountDownLatch(1);
        CountDownLatch done2 = new CountDownLatch(2);
        List<SupplierBillPaymentResponse> ok2 = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> err2 = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < 2; i++) {
            final int idx = i;
            executor.submit(() -> {
                ready2.countDown();
                try {
                    start2.await();
                    setupSecurityContext(UUID.randomUUID(), "admin" + idx + "@lavivante.com");
                    ok2.add(paymentService.recordPayment(
                            propertyA.getId(), bill2.getId(), "KEY-CONC-Y-" + idx, cashPaymentRequest("3000.00")
                    ));
                } catch (Throwable t) {
                    err2.add(t);
                } finally {
                    done2.countDown();
                }
            });
        }
        ready2.await(5, TimeUnit.SECONDS);
        start2.countDown();
        done2.await(15, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(ok2).hasSize(1);
        assertThat(err2).hasSize(1);
        assertThat(err2.get(0)).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("exceeds remaining outstanding payable");
    }

    @Test
    @DisplayName("Z & AA. Atomic rollback on failure and database immutability")
    void testZAA_RollbackAndImmutability() {
        OperatingExpenseResponse bill = createUnpaidBillFixture(propertyA.getId(), "Rollback Vendor", "5000.00", "INV-ZAA");
        SupplierBillPaymentResponse paid = paymentService.recordPayment(
                propertyA.getId(), bill.getId(), "KEY-ZAA-1", cashPaymentRequest("2000.00")
        );

        JdbcTemplate admin = createAdminJdbcTemplate();
        assertThatThrownBy(() -> admin.update(
                "UPDATE supplier_bill_payments SET amount = 999.00 WHERE id = ?", paid.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> admin.update(
                "DELETE FROM supplier_bill_payments WHERE id = ?", paid.getId()
        )).isInstanceOf(DataAccessException.class);

        // Disable 1010 Cash to force failure inside fn_post_journal_entry -> full rollback
        admin.update("UPDATE finance_accounts SET is_active = FALSE WHERE property_id = ? AND account_code = '1010'", propertyA.getId());
        assertThatThrownBy(() -> paymentService.recordPayment(
                propertyA.getId(), bill.getId(), "KEY-ZAA-FAIL", cashPaymentRequest("1000.00")
        )).isInstanceOf(BusinessValidationException.class);

        Integer payCount = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM supplier_bill_payments WHERE operating_expense_id = ?", Integer.class, bill.getId()
        );
        assertThat(payCount).isEqualTo(1);
    }

    @Test
    @DisplayName("Z2. Concurrent payments against separate bills succeed independently without blocking")
    void testZ2_ConcurrentSeparateBillsSucceed() throws Exception {
        OperatingExpenseResponse billA = createUnpaidBillFixture(propertyA.getId(), "Sep Vendor A", "3000.00", "INV-SEP-A");
        OperatingExpenseResponse billB = createUnpaidBillFixture(propertyA.getId(), "Sep Vendor B", "4000.00", "INV-SEP-B");

        ExecutorService executor = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        CountDownLatch done = new CountDownLatch(2);
        List<SupplierBillPaymentResponse> results = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        executor.submit(() -> {
            ready.countDown();
            try {
                start.await();
                setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
                results.add(paymentService.recordPayment(propertyA.getId(), billA.getId(), "KEY-SEP-A", cashPaymentRequest("3000.00")));
            } catch (Throwable t) {
                errors.add(t);
            } finally {
                done.countDown();
            }
        });
        executor.submit(() -> {
            ready.countDown();
            try {
                start.await();
                setupSecurityContext(UUID.randomUUID(), "admin@lavivante.com");
                results.add(paymentService.recordPayment(propertyA.getId(), billB.getId(), "KEY-SEP-B", bankPaymentRequest("4000.00", "UTR-SEP-B")));
            } catch (Throwable t) {
                errors.add(t);
            } finally {
                done.countDown();
            }
        });

        ready.await(5, TimeUnit.SECONDS);
        start.countDown();
        done.await(15, TimeUnit.SECONDS);
        executor.shutdownNow();

        assertThat(errors).isEmpty();
        assertThat(results).hasSize(2);
    }

    @Test
    @DisplayName("Z3. Duplicate BANK_PAYMENT external_reference rejected within property under different idempotency keys; allowed across properties")
    void testZ3_DuplicateBankReferenceControl() {
        OperatingExpenseResponse billA1 = createUnpaidBillFixture(propertyA.getId(), "BankDup A1", "5000.00", "INV-BD-A1");
        OperatingExpenseResponse billA2 = createUnpaidBillFixture(propertyA.getId(), "BankDup A2", "5000.00", "INV-BD-A2");
        OperatingExpenseResponse billB1 = createUnpaidBillFixture(propertyB.getId(), "BankDup B1", "5000.00", "INV-BD-B1");

        paymentService.recordPayment(propertyA.getId(), billA1.getId(), "KEY-BD-1", bankPaymentRequest("2000.00", "UTR-DUP-999"));

        assertThatThrownBy(() -> paymentService.recordPayment(
                propertyA.getId(), billA2.getId(), "KEY-BD-2", bankPaymentRequest("1500.00", " utr-dup-999 ")
        ))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("already been used");

        // Same external reference is permitted in a different property
        SupplierBillPaymentResponse propBRes = paymentService.recordPayment(
                propertyB.getId(), billB1.getId(), "KEY-BD-3", bankPaymentRequest("2000.00", "UTR-DUP-999")
        );
        assertThat(propBRes.getStatus()).isEqualTo(SupplierPaymentStatus.POSTED);
    }

    @Test
    @DisplayName("Z4. DB trigger blocks direct pms_app overpayment and invalid journal line attachment; lock helper enforces property scope and least privilege")
    void testZ4_DatabaseTriggerAndLockHelperSecurity() {
        OperatingExpenseResponse bill = createUnpaidBillFixture(propertyA.getId(), "DB Guard Vendor", "3000.00", "INV-DBG-1");
        paymentService.recordPayment(propertyA.getId(), bill.getId(), "KEY-DBG-1", cashPaymentRequest("2000.00"));

        UUID apAccountId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '2010'", UUID.class, propertyA.getId()
        );
        UUID cashAccountId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, propertyA.getId()
        );
        UUID bankAccountId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1020'", UUID.class, propertyA.getId()
        );
        UUID openPeriodId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' LIMIT 1", UUID.class, propertyA.getId()
        );

        // 1. Direct pms_app SQL insert attempting overpayment (2000 existing + 1500 > 3000) with a matching POSTED journal
        UUID overPayId = UUID.randomUUID();
        UUID overJournalId = UUID.randomUUID();
        assertThatThrownBy(() -> {
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_entries (
                        id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date, entry_type,
                        source_type, source_id, description, currency, total_amount, status, created_by
                    ) VALUES (?, ?, 'JRN-DBG-OVER', ?, ?, ?, 'STANDARD', 'SUPPLIER_BILL_PAYMENT', ?, 'Overpay test', 'INR', 0.00, 'DRAFT', 'test')
                    """, overJournalId, propertyA.getId(), openPeriodId, Date.valueOf(today), Date.valueOf(today), overPayId);
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount)
                    VALUES (?, ?, ?, 1, ?, 1500.00, 0.00), (?, ?, ?, 2, ?, 0.00, 1500.00)
                    """, UUID.randomUUID(), propertyA.getId(), overJournalId, apAccountId,
                    UUID.randomUUID(), propertyA.getId(), overJournalId, cashAccountId);
            appJdbcTemplate.execute("SELECT fn_post_journal_entry('" + overJournalId + "'::UUID, 'test')");
            appJdbcTemplate.update("""
                    INSERT INTO supplier_bill_payments (
                        id, property_id, operating_expense_id, vendor_id, payment_number,
                        payment_method, amount, currency, payment_date, accounting_date, status,
                        verification_mode, external_reference, verified_at, verified_by,
                        debit_account_id, credit_account_id, journal_entry_id, idempotency_key, request_fingerprint, created_by
                    ) VALUES (?, ?, ?, ?, 'SBP-DBG-OVER', 'CASH_PAYMENT', 1500.00, 'INR', ?, ?, 'POSTED',
                        'CASH_VOUCHER_ACK', NULL, CURRENT_TIMESTAMP, 'test', ?, ?, ?, 'KEY-DBG-OVER', 'FP-DBG-OVER', 'test')
                    """, overPayId, propertyA.getId(), bill.getId(), bill.getVendorId(),
                    Date.valueOf(today), Date.valueOf(today), apAccountId, cashAccountId, overJournalId);
        }).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("exceed source bill");

        // 2. Direct pms_app SQL insert attaching a journal whose lines credit wrong account (1020 instead of 1010)
        UUID badLinePayId = UUID.randomUUID();
        UUID badLineJournalId = UUID.randomUUID();
        assertThatThrownBy(() -> {
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_entries (
                        id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date, entry_type,
                        source_type, source_id, description, currency, total_amount, status, created_by
                    ) VALUES (?, ?, 'JRN-DBG-LINE', ?, ?, ?, 'STANDARD', 'SUPPLIER_BILL_PAYMENT', ?, 'Bad line test', 'INR', 0.00, 'DRAFT', 'test')
                    """, badLineJournalId, propertyA.getId(), openPeriodId, Date.valueOf(today), Date.valueOf(today), badLinePayId);
            appJdbcTemplate.update("""
                    INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount)
                    VALUES (?, ?, ?, 1, ?, 500.00, 0.00), (?, ?, ?, 2, ?, 0.00, 500.00)
                    """, UUID.randomUUID(), propertyA.getId(), badLineJournalId, apAccountId,
                    UUID.randomUUID(), propertyA.getId(), badLineJournalId, bankAccountId);
            appJdbcTemplate.execute("SELECT fn_post_journal_entry('" + badLineJournalId + "'::UUID, 'test')");
            appJdbcTemplate.update("""
                    INSERT INTO supplier_bill_payments (
                        id, property_id, operating_expense_id, vendor_id, payment_number,
                        payment_method, amount, currency, payment_date, accounting_date, status,
                        verification_mode, external_reference, verified_at, verified_by,
                        debit_account_id, credit_account_id, journal_entry_id, idempotency_key, request_fingerprint, created_by
                    ) VALUES (?, ?, ?, ?, 'SBP-DBG-LINE', 'CASH_PAYMENT', 500.00, 'INR', ?, ?, 'POSTED',
                        'CASH_VOUCHER_ACK', NULL, CURRENT_TIMESTAMP, 'test', ?, ?, ?, 'KEY-DBG-LINE', 'FP-DBG-LINE', 'test')
                    """, badLinePayId, propertyA.getId(), bill.getId(), bill.getVendorId(),
                    Date.valueOf(today), Date.valueOf(today), apAccountId, cashAccountId, badLineJournalId);
        }).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("lines do not match");

        // 3. Verify lock helper SECURITY DEFINER, no PUBLIC execute privilege, and clear failure for wrong/missing property
        Map<String, Object> fnMeta = appJdbcTemplate.queryForMap("""
                SELECT p.prosecdef,
                       has_function_privilege('public', p.oid, 'EXECUTE') AS public_exec,
                       has_function_privilege('pms_app', p.oid, 'EXECUTE') AS app_exec
                FROM pg_proc p
                WHERE p.proname = 'fn_lock_operating_expense_for_payment'
                """);
        assertThat(fnMeta.get("prosecdef")).isEqualTo(true);
        assertThat(fnMeta.get("public_exec")).isEqualTo(false);
        assertThat(fnMeta.get("app_exec")).isEqualTo(true);

        assertThatThrownBy(() -> appJdbcTemplate.queryForObject(
                "SELECT fn_lock_operating_expense_for_payment(?, ?)", UUID.class, propertyB.getId(), bill.getId()
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("not found for property");
    }

    private OperatingExpenseResponse createUnpaidBillFixture(UUID propId, String vendorName, String amount, String invoiceNo) {
        FinanceVendorCreateRequest vReq = new FinanceVendorCreateRequest();
        vReq.setVendorName(vendorName);
        FinanceVendorResponse vendor = operatingExpenseService.registerVendor(propId, vReq);

        OperatingExpenseCreateRequest eReq = new OperatingExpenseCreateRequest();
        eReq.setVendorId(vendor.getId());
        eReq.setExpenseCategory(OperatingExpenseCategory.UTILITIES);
        eReq.setPaymentType(ExpensePaymentType.VENDOR_BILL_UNPAID);
        eReq.setVendorInvoiceNumber(invoiceNo);
        eReq.setAmount(new BigDecimal(amount));
        eReq.setCurrency("INR");
        eReq.setDescription("Unpaid bill " + invoiceNo);
        eReq.setEvidenceReference("SCAN-" + invoiceNo);
        return operatingExpenseService.recordExpense(propId, "KEY-BILL-" + UUID.randomUUID(), eReq);
    }

    private SupplierBillPaymentCreateRequest cashPaymentRequest(String amount) {
        SupplierBillPaymentCreateRequest req = new SupplierBillPaymentCreateRequest();
        req.setPaymentMethod(SupplierPaymentMethod.CASH_PAYMENT);
        req.setAmount(new BigDecimal(amount));
        req.setCurrency("INR");
        req.setCashDisbursementAcknowledged(true);
        req.setVerificationNotes("Cash paid to supplier representative with signed voucher");
        return req;
    }

    private SupplierBillPaymentCreateRequest bankPaymentRequest(String amount, String externalRef) {
        SupplierBillPaymentCreateRequest req = new SupplierBillPaymentCreateRequest();
        req.setPaymentMethod(SupplierPaymentMethod.BANK_PAYMENT);
        req.setAmount(new BigDecimal(amount));
        req.setCurrency("INR");
        req.setExternalReference(externalRef);
        req.setBankDebitVerified(true);
        req.setVerificationNotes("Confirmed bank debit on property statement");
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

    private void initializePropertyFinances(UUID propertyId) {
        LocalDate monthStart = today.withDayOfMonth(1);
        JdbcTemplate admin = createAdminJdbcTemplate();
        admin.execute(
                "SELECT fn_initialize_property_finances('" + propertyId + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + monthStart + "'::DATE)"
        );
        admin.update(
                "UPDATE property_financial_settings SET expense_tax_policy = 'GROSS_EXPENSE_ONLY' WHERE property_id = ?",
                propertyId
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
