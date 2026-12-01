package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.request.DepositApplicationRequest;
import com.homestay.pms_backend.dto.request.EarnedChargePostRequest;
import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;
import com.homestay.pms_backend.dto.response.DepositApplicationResponse;
import com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Guest;
import com.homestay.pms_backend.entity.GuestDepositApplication;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.AdvanceReceiptStatus;
import com.homestay.pms_backend.enums.DepositApplicationStatus;
import com.homestay.pms_backend.enums.FolioAuditAction;
import com.homestay.pms_backend.enums.IdentityDocumentType;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.ReservationRoomStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.repository.BookingSourceRepository;
import com.homestay.pms_backend.repository.GuestDepositApplicationRepository;
import com.homestay.pms_backend.repository.GuestFolioRepository;
import com.homestay.pms_backend.repository.GuestRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomAssignmentRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.service.AdvanceReceiptService;
import com.homestay.pms_backend.service.DepositApplicationService;
import com.homestay.pms_backend.service.EarnedAccommodationChargeService;
import com.homestay.pms_backend.service.FolioService;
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

import java.sql.Date;

import java.math.BigDecimal;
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
@DisplayName("Step 3.4.3.13B.6A: V18 Guest Advance Deposit Application Integration Tests")
class GuestDepositApplicationIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private DepositApplicationService depositApplicationService;

    @Autowired
    private AdvanceReceiptService advanceReceiptService;

    @Autowired
    private EarnedAccommodationChargeService chargeService;

    @Autowired
    private FolioService folioService;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomTypeRepository roomTypeRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private GuestRepository guestRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private ReservationRoomRepository reservationRoomRepository;

    @Autowired
    private RoomAssignmentRepository roomAssignmentRepository;

    @Autowired
    private GuestFolioRepository guestFolioRepository;

    @Autowired
    private GuestDepositApplicationRepository depositAppRepository;

    @Autowired
    private BookingSourceRepository bookingSourceRepository;

    @Autowired
    private JdbcTemplate appJdbcTemplate;

    private Property testPropertyA;
    private Property testPropertyB;
    private RoomType testRoomTypeA;
    private Room testRoom101;
    private Room testRoom102;
    private Guest testGuest;
    private UUID directBookingSourceId;
    private LocalDate today;

    private final List<UUID> createdPropertyIds = new ArrayList<>();
    private final List<UUID> createdGuestIds = new ArrayList<>();

    @BeforeEach
    void setUp() {
        today = LocalDate.now(ZoneId.of("Asia/Kolkata"));

        BookingSource directSource = bookingSourceRepository.findByCode("DIRECT")
                .orElseGet(() -> {
                    BookingSource s = new BookingSource();
                    s.setCode("DIRECT");
                    s.setName("Direct Front Desk");
                    s.setActive(true);
                    return bookingSourceRepository.saveAndFlush(s);
                });
        directBookingSourceId = directSource.getId();

        testPropertyA = createProperty("La Vivante Homestay " + UUID.randomUUID().toString().substring(0, 6), "LV-" + UUID.randomUUID().toString().substring(0, 6));
        testPropertyB = createProperty("El Hogar Heritage " + UUID.randomUUID().toString().substring(0, 6), "EH-" + UUID.randomUUID().toString().substring(0, 6));

        // Initialize finances for Property A (cutover at start of previous month so recent past nights & today both have OPEN periods)
        LocalDate prevMonthStart = today.minusMonths(1).withDayOfMonth(1);
        LocalDate currMonthStart = today.withDayOfMonth(1);
        LocalDate currMonthEnd = currMonthStart.plusMonths(1).minusDays(1);
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();

        adminJdbc.execute(
                "SELECT fn_initialize_property_finances('" + testPropertyA.getId() + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + prevMonthStart + "'::DATE)"
        );
        adminJdbc.update(
                "INSERT INTO finance_accounting_periods (property_id, period_name, fiscal_year, period_number, start_date, end_date, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, 'OPEN')",
                testPropertyA.getId(),
                "FY" + currMonthStart.getYear() + "-M" + String.format("%02d", currMonthStart.getMonthValue()),
                currMonthStart.getMonthValue() >= 4 ? currMonthStart.getYear() : currMonthStart.getYear() - 1,
                (short) (currMonthStart.getMonthValue() >= 4 ? currMonthStart.getMonthValue() - 3 : currMonthStart.getMonthValue() + 9),
                Date.valueOf(currMonthStart),
                Date.valueOf(currMonthEnd)
        );
        adminJdbc.update(
                "UPDATE property_financial_settings SET room_revenue_tax_policy = 'TAX_EXCLUDED_PURE_REVENUE' WHERE property_id = ?",
                testPropertyA.getId()
        );

        // Initialize finances for Property B
        adminJdbc.execute(
                "SELECT fn_initialize_property_finances('" + testPropertyB.getId() + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + prevMonthStart + "'::DATE)"
        );
        adminJdbc.update(
                "INSERT INTO finance_accounting_periods (property_id, period_name, fiscal_year, period_number, start_date, end_date, status) " +
                        "VALUES (?, ?, ?, ?, ?, ?, 'OPEN')",
                testPropertyB.getId(),
                "FY" + currMonthStart.getYear() + "-M" + String.format("%02d", currMonthStart.getMonthValue()),
                currMonthStart.getMonthValue() >= 4 ? currMonthStart.getYear() : currMonthStart.getYear() - 1,
                (short) (currMonthStart.getMonthValue() >= 4 ? currMonthStart.getMonthValue() - 3 : currMonthStart.getMonthValue() + 9),
                Date.valueOf(currMonthStart),
                Date.valueOf(currMonthEnd)
        );
        adminJdbc.update(
                "UPDATE property_financial_settings SET room_revenue_tax_policy = 'TAX_EXCLUDED_PURE_REVENUE' WHERE property_id = ?",
                testPropertyB.getId()
        );

        testGuest = new Guest();
        testGuest.setName("Aditya Roy");
        testGuest.setPhone("+919876543299");
        testGuest.setEmail("aditya-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com");
        testGuest.setIdType(IdentityDocumentType.PASSPORT);
        testGuest.setIdNumber("P" + UUID.randomUUID().toString().substring(0, 7));
        testGuest.setActive(true);
        testGuest = guestRepository.saveAndFlush(testGuest);
        createdGuestIds.add(testGuest.getId());

        createAdminJdbcTemplate().update(
                "INSERT INTO guest_property_associations (guest_id, property_id, first_associated_at, last_activity_at, association_source) " +
                        "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'REGISTRATION') " +
                        "ON CONFLICT (guest_id, property_id) DO NOTHING",
                testGuest.getId(), testPropertyA.getId()
        );
        createAdminJdbcTemplate().update(
                "INSERT INTO guest_property_associations (guest_id, property_id, first_associated_at, last_activity_at, association_source) " +
                        "VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'REGISTRATION') " +
                        "ON CONFLICT (guest_id, property_id) DO NOTHING",
                testGuest.getId(), testPropertyB.getId()
        );

        testRoomTypeA = new RoomType();
        testRoomTypeA.setPropertyId(testPropertyA.getId());
        testRoomTypeA.setName("Orchid Suite");
        testRoomTypeA.setCode("OS-" + UUID.randomUUID().toString().substring(0, 4));
        testRoomTypeA.setCategory(RoomTypeCategory.SUITE);
        testRoomTypeA.setBaseOccupancy(2);
        testRoomTypeA.setMaxOccupancy(3);
        testRoomTypeA.setActive(true);
        testRoomTypeA = roomTypeRepository.saveAndFlush(testRoomTypeA);

        testRoom101 = createPhysicalRoom(testPropertyA.getId(), testRoomTypeA.getId(), "Suite-101");
        testRoom102 = createPhysicalRoom(testPropertyA.getId(), testRoomTypeA.getId(), "Suite-102");

        setupSecurityContext(UUID.randomUUID(), "cashier@lavivante.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        adminJdbc.execute("TRUNCATE TABLE guest_deposit_applications CASCADE");
        adminJdbc.execute("TRUNCATE TABLE guest_earned_accommodation_charges CASCADE");
        adminJdbc.execute("TRUNCATE TABLE guest_advance_receipts CASCADE");
        adminJdbc.execute("TRUNCATE TABLE guest_folio_audit_events, guest_folio_lines, guest_folios CASCADE");
        adminJdbc.execute("TRUNCATE TABLE finance_audit_events, finance_journal_lines, finance_journal_entries CASCADE");
        adminJdbc.execute("TRUNCATE TABLE finance_accounting_periods, finance_accounts, property_financial_settings CASCADE");

        for (UUID propId : createdPropertyIds) {
            try {
                adminJdbc.update("DELETE FROM room_assignments WHERE reservation_room_id IN (SELECT id FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id = ?))", propId);
                adminJdbc.update("DELETE FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id = ?)", propId);
                adminJdbc.update("DELETE FROM reservations WHERE property_id = ?", propId);
                adminJdbc.update("DELETE FROM guest_property_associations WHERE property_id = ?", propId);
                adminJdbc.update("DELETE FROM rooms WHERE property_id = ?", propId);
                adminJdbc.update("DELETE FROM room_types WHERE property_id = ?", propId);
                adminJdbc.update("DELETE FROM properties WHERE id = ?", propId);
            } catch (Exception ignored) {
            }
        }

        for (UUID guestId : createdGuestIds) {
            adminJdbc.update("DELETE FROM guest_property_associations WHERE guest_id = ?", guestId);
            adminJdbc.update("DELETE FROM guests WHERE id = ?", guestId);
        }

        createdPropertyIds.clear();
        createdGuestIds.clear();
    }

    @Test
    @DisplayName("A. Full application of one receipt against earned Guest AR")
    void testA_FullApplicationOfOneReceipt() {
        // Setup: 2 nights earned room charge = 7000.00 AR. 1 advance receipt of 5000.00.
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 2, new BigDecimal("5000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("5000.00"));

        String key = "KEY-APP-A-" + UUID.randomUUID();
        DepositApplicationResponse resp = depositApplicationService.applyDeposit(fixture.folio.getId(), key, req);

        assertThat(resp).isNotNull();
        assertThat(resp.getAmount()).isEqualByComparingTo("5000.00");
        assertThat(resp.getStatus()).isEqualTo(DepositApplicationStatus.POSTED);
        assertThat(resp.getDebitAccountCode()).isEqualTo("2100");
        assertThat(resp.getCreditAccountCode()).isEqualTo("1100");
        assertThat(resp.getApplicationNumber()).startsWith("APP-");

        // Verify summary
        FolioFinancialSummaryResponse summary = chargeService.getFolioFinancialSummary(fixture.folio.getId());
        assertThat(summary.getPostedEarnedCharges()).isEqualByComparingTo("7000.00");
        assertThat(summary.getAdvanceReceiptsTotal()).isEqualByComparingTo("5000.00");
        assertThat(summary.getDepositApplicationsTotal()).isEqualByComparingTo("5000.00");
        assertThat(summary.getActualOutstandingReceivable()).isEqualByComparingTo("2000.00");
        assertThat(summary.getUnappliedDepositLiability()).isEqualByComparingTo("0.00");
        assertThat(summary.getHypotheticalSettlementRemaining()).isEqualByComparingTo("2000.00");
        assertThat(summary.getFolioLedgerGuestArBalance()).isEqualByComparingTo("2000.00");
        assertThat(summary.getFolioLedgerAdvanceDepositsBalance()).isEqualByComparingTo("0.00");
        assertThat(summary.isFolioSubledgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("B. Partial application of advance receipt")
    void testB_PartialApplication() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 2, new BigDecimal("5000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("2000.00"));

        DepositApplicationResponse resp = depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-B", req);
        assertThat(resp.getAmount()).isEqualByComparingTo("2000.00");

        FolioFinancialSummaryResponse summary = chargeService.getFolioFinancialSummary(fixture.folio.getId());
        assertThat(summary.getDepositApplicationsTotal()).isEqualByComparingTo("2000.00");
        assertThat(summary.getActualOutstandingReceivable()).isEqualByComparingTo("5000.00");
        assertThat(summary.getUnappliedDepositLiability()).isEqualByComparingTo("3000.00");
        assertThat(summary.getHypotheticalSettlementRemaining()).isEqualByComparingTo("2000.00");
        assertThat(summary.getFolioLedgerGuestArBalance()).isEqualByComparingTo("5000.00");
        assertThat(summary.getFolioLedgerAdvanceDepositsBalance()).isEqualByComparingTo("3000.00");
        assertThat(summary.isFolioSubledgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("C. Repeated partial applications exhausting available deposit")
    void testC_RepeatedPartialApplications() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 2, new BigDecimal("5000.00")
        );

        // App 1: 2000.00
        DepositApplicationRequest req1 = new DepositApplicationRequest();
        req1.setAdvanceReceiptId(fixture.receipt.getId());
        req1.setAmount(new BigDecimal("2000.00"));
        depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-C-1", req1);

        // App 2: 1500.00
        DepositApplicationRequest req2 = new DepositApplicationRequest();
        req2.setAdvanceReceiptId(fixture.receipt.getId());
        req2.setAmount(new BigDecimal("1500.00"));
        depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-C-2", req2);

        // App 3: 1500.00 (exhausts the 5000.00 receipt)
        DepositApplicationRequest req3 = new DepositApplicationRequest();
        req3.setAdvanceReceiptId(fixture.receipt.getId());
        req3.setAmount(new BigDecimal("1500.00"));
        depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-C-3", req3);

        FolioFinancialSummaryResponse summary = chargeService.getFolioFinancialSummary(fixture.folio.getId());
        assertThat(summary.getDepositApplicationsTotal()).isEqualByComparingTo("5000.00");
        assertThat(summary.getActualOutstandingReceivable()).isEqualByComparingTo("2000.00");
        assertThat(summary.getUnappliedDepositLiability()).isEqualByComparingTo("0.00");
        assertThat(summary.isFolioSubledgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("D. Overapplication rejected (requested exceeds available unapplied balance on receipt)")
    void testD_OverapplicationRejected() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 2, new BigDecimal("3000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("3500.00")); // receipt only has 3000.00

        assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-D", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("exceeds available unapplied balance on receipt");
    }

    @Test
    @DisplayName("E. Amount exceeds Guest AR rejected (cannot create negative accounts receivable)")
    void testE_AmountExceedsGuestArRejected() {
        // Earned charges = 1 night at 2000.00. Advance receipt = 5000.00.
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("2000.00"), 1, new BigDecimal("5000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("3000.00")); // exceeds folio AR of 2000.00

        assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-E", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("exceeds remaining eligible Guest AR on folio");
    }

    @Test
    @DisplayName("F. Application against unposted receipt rejected")
    void testF_ApplicationAgainstUnpostedReceiptRejected() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        UUID draftJournalId = UUID.randomUUID();
        UUID draftReceiptId = UUID.randomUUID();
        JdbcTemplate admin = createAdminJdbcTemplate();

        admin.update("""
                INSERT INTO finance_journal_entries (
                    id, property_id, accounting_period_id, entry_number, transaction_date,
                    accounting_date, entry_type, status, currency, description, reference,
                    source_type, source_id, idempotency_key, total_amount, created_by
                ) VALUES (
                    ?, ?, (SELECT id FROM finance_accounting_periods WHERE property_id = ? AND CURRENT_DATE BETWEEN start_date AND end_date LIMIT 1),
                    'JE-DRAFT-F', CURRENT_DATE, CURRENT_DATE, 'STANDARD', 'DRAFT', 'INR',
                    'Draft JE', 'REF', 'ADVANCE_RECEIPT', gen_random_uuid(), 'IDEM-DRAFT-JE', 0.00, 'test'
                )
                """, draftJournalId, testPropertyA.getId(), testPropertyA.getId());

        try {
            admin.execute("ALTER TABLE guest_advance_receipts DISABLE TRIGGER trg_enforce_advance_receipt_immutability");
            admin.update("""
                    INSERT INTO guest_advance_receipts (
                        id, property_id, folio_id, reservation_id, guest_id, receipt_number,
                        payment_method, amount, currency, status, verification_mode,
                        debit_account_id, credit_account_id, journal_entry_id, idempotency_key,
                        request_fingerprint, created_by, updated_by
                    ) VALUES (
                        ?, ?, ?, ?, ?, 'REC-DRAFT-F',
                        'CASH', 1000.00, 'INR', 'DRAFT', 'PHYSICAL_CASH_ACKNOWLEDGED',
                        ?, ?, ?, 'IDEM-DRAFT-REC',
                        'FINGERPRINT-DRAFT', 'test', 'test'
                    )
                    """,
                    draftReceiptId, testPropertyA.getId(), fixture.folio.getId(), fixture.reservation.getId(), testGuest.getId(),
                    fixture.receipt.getDebitAccountId(), fixture.receipt.getCreditAccountId(), draftJournalId
            );
        } finally {
            admin.execute("ALTER TABLE guest_advance_receipts ENABLE TRIGGER trg_enforce_advance_receipt_immutability");
        }

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(draftReceiptId);
        req.setAmount(new BigDecimal("1000.00"));

        try {
            assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-F", req))
                    .isInstanceOf(BusinessValidationException.class)
                    .hasMessageContaining("Receipt must be POSTED");
        } finally {
            admin.execute("ALTER TABLE guest_advance_receipts DISABLE TRIGGER trg_enforce_advance_receipt_immutability");
            admin.update("DELETE FROM guest_advance_receipts WHERE id = ?", draftReceiptId);
            admin.execute("ALTER TABLE guest_advance_receipts ENABLE TRIGGER trg_enforce_advance_receipt_immutability");
            admin.update("DELETE FROM finance_journal_entries WHERE id = ?", draftJournalId);
        }
    }

    @Test
    @DisplayName("G. Cross-property receipt rejected")
    void testG_CrossPropertyReceiptRejected() {
        FolioFixture fixtureA = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );
        FolioFixture fixtureB = createFolioAtPropertyB(new BigDecimal("2000.00"));

        // Attempt to apply Property B's receipt to Property A's folio
        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixtureB.receipt.getId());
        req.setAmount(new BigDecimal("1000.00"));

        assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixtureA.folio.getId(), "KEY-G", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Advance receipt belongs to a different property");
    }

    @Test
    @DisplayName("H. Cross-folio receipt rejected")
    void testH_CrossFolioReceiptRejected() {
        FolioFixture fixture1 = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00"), testRoom101
        );
        FolioFixture fixture2 = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("4000.00"), 1, new BigDecimal("4000.00"), testRoom102
        );

        // Attempt to apply folio 2's receipt to folio 1
        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture2.receipt.getId());
        req.setAmount(new BigDecimal("1000.00"));

        assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixture1.folio.getId(), "KEY-H", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Advance receipt belongs to a different folio");
    }

    @Test
    @DisplayName("I. Concurrent applications on the same receipt serialize without overdraft")
    void testI_ConcurrentApplicationsSameReceipt() throws Exception {
        // Earned AR = 7000.00. Advance Receipt = 3000.00.
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 2, new BigDecimal("3000.00")
        );

        int threads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);

        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        List<DepositApplicationResponse> successes = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    setupSecurityContext(UUID.randomUUID(), "cashier" + idx + "@lavivante.com");
                    DepositApplicationRequest req = new DepositApplicationRequest();
                    req.setAdvanceReceiptId(fixture.receipt.getId());
                    req.setAmount(new BigDecimal("2000.00")); // Each tries to take 2000 out of 3000
                    DepositApplicationResponse resp = depositApplicationService.applyDeposit(
                            fixture.folio.getId(), "KEY-CONC-I-" + idx, req
                    );
                    successes.add(resp);
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();
        doneLatch.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        // Exactly 1 must succeed and 1 must fail with overapplication
        assertThat(successes).hasSize(1);
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("exceeds available unapplied balance");

        // Verify total applied is strictly 2000.00
        FolioFinancialSummaryResponse summary = chargeService.getFolioFinancialSummary(fixture.folio.getId());
        assertThat(summary.getDepositApplicationsTotal()).isEqualByComparingTo("2000.00");
        assertThat(summary.getUnappliedDepositLiability()).isEqualByComparingTo("1000.00");
    }

    @Test
    @DisplayName("J. Concurrent applications using separate receipts on same folio serialize without negative AR")
    void testJ_ConcurrentApplicationsSeparateReceipts() throws Exception {
        // Earned AR = 3000.00. Receipt 1 = 2000.00, Receipt 2 = 2000.00.
        // Total deposits = 4000.00 > AR 3000.00.
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3000.00"), 1, new BigDecimal("2000.00")
        );

        // Add a second advance receipt of 2000.00 to the same folio
        AdvanceReceiptCreateRequest payReq2 = new AdvanceReceiptCreateRequest();
        payReq2.setAmount(new BigDecimal("2000.00"));
        payReq2.setPaymentMethod(PaymentMethod.BANK_TRANSFER);
        payReq2.setExternalReference("NEFT-CONC-J");
        payReq2.setVerified(true);
        payReq2.setVerificationNotes("Bank verified");
        AdvanceReceiptResponse receipt2 = advanceReceiptService.recordAdvanceReceipt(fixture.folio.getId(), "KEY-PAY-J2", payReq2);

        int threads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch doneLatch = new CountDownLatch(threads);

        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());
        List<DepositApplicationResponse> successes = Collections.synchronizedList(new ArrayList<>());

        UUID[] receiptIds = new UUID[]{fixture.receipt.getId(), receipt2.getId()};

        for (int i = 0; i < threads; i++) {
            final int idx = i;
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    setupSecurityContext(UUID.randomUUID(), "cashier" + idx + "@lavivante.com");
                    DepositApplicationRequest req = new DepositApplicationRequest();
                    req.setAdvanceReceiptId(receiptIds[idx]);
                    req.setAmount(new BigDecimal("2000.00")); // Each tries to apply 2000; total AR is only 3000
                    DepositApplicationResponse resp = depositApplicationService.applyDeposit(
                            fixture.folio.getId(), "KEY-CONC-J-" + idx, req
                    );
                    successes.add(resp);
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    doneLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();
        doneLatch.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        // One succeeds with 2000.00, the other fails because remaining AR is only 1000.00 < 2000.00
        assertThat(successes).hasSize(1);
        assertThat(errors).hasSize(1);
        assertThat(errors.get(0)).isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("exceeds remaining eligible Guest AR on folio");
    }

    @Test
    @DisplayName("K. Duplicate request retry returns identical replayed response")
    void testK_DuplicateRequestRetry() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("1500.00"));

        String key = "KEY-IDEM-K";
        IdempotentResult<DepositApplicationResponse> first =
                depositApplicationService.applyDepositIdempotent(fixture.folio.getId(), key, req);
        assertThat(first.replayed()).isFalse();

        IdempotentResult<DepositApplicationResponse> second =
                depositApplicationService.applyDepositIdempotent(fixture.folio.getId(), key, req);
        assertThat(second.replayed()).isTrue();
        assertThat(second.data().getId()).isEqualTo(first.data().getId());
        assertThat(second.data().getApplicationNumber()).isEqualTo(first.data().getApplicationNumber());
    }

    @Test
    @DisplayName("L. Changed payload with same key is rejected with conflict")
    void testL_ChangedPayloadWithSameKeyRejected() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        DepositApplicationRequest req1 = new DepositApplicationRequest();
        req1.setAdvanceReceiptId(fixture.receipt.getId());
        req1.setAmount(new BigDecimal("1000.00"));

        String key = "KEY-IDEM-L";
        depositApplicationService.applyDeposit(fixture.folio.getId(), key, req1);

        DepositApplicationRequest req2 = new DepositApplicationRequest();
        req2.setAdvanceReceiptId(fixture.receipt.getId());
        req2.setAmount(new BigDecimal("2000.00")); // modified amount

        assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixture.folio.getId(), key, req2))
                .isInstanceOf(IdempotencyConflictException.class);
    }

    @Test
    @DisplayName("M. Retry survives expiration/purging of HTTP idempotency record")
    void testM_RetryAfterHttpCacheExpiry() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("1000.00"));

        String key = "KEY-DURABLE-M";
        IdempotentResult<DepositApplicationResponse> first =
                depositApplicationService.applyDepositIdempotent(fixture.folio.getId(), key, req);
        assertThat(first.replayed()).isFalse();

        // Purge HTTP cache entry
        createAdminJdbcTemplate().update("DELETE FROM api_idempotency_keys WHERE idempotency_key = ?", key);

        // Replay request
        IdempotentResult<DepositApplicationResponse> replay =
                depositApplicationService.applyDepositIdempotent(fixture.folio.getId(), key, req);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.data().getId()).isEqualTo(first.data().getId());
    }

    @Test
    @DisplayName("N. Closed accounting period blocks deposit application")
    void testN_ClosedAccountingPeriodBlocksApplication() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        // Close the accounting period
        createAdminJdbcTemplate().update(
                "UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP, closed_by = 'admin' WHERE property_id = ?",
                testPropertyA.getId()
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("1000.00"));

        assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-N", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No OPEN accounting period found");
    }

    @Test
    @DisplayName("O. Locked accounting date blocks deposit application")
    void testO_LockedAccountingDateBlocksApplication() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        // Lock books until tomorrow
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?",
                today.plusDays(1), testPropertyA.getId()
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("1000.00"));

        assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-O", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("is in a locked accounting period");
    }

    @Test
    @DisplayName("P & Q. Correct Debit 2100 and Credit 1100 in General Ledger")
    void testPQ_CorrectDebitAndCreditAccounts() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("2500.00"));

        DepositApplicationResponse resp = depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-PQ", req);

        // Verify Journal Entry lines
        List<Map<String, Object>> lines = appJdbcTemplate.queryForList("""
                SELECT jl.line_number, jl.debit_amount, jl.credit_amount, a.account_code
                FROM finance_journal_lines jl
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE jl.journal_entry_id = ?
                ORDER BY jl.line_number ASC
                """, resp.getJournalEntryId());

        assertThat(lines).hasSize(2);

        // Line 1: Debit 2100 (2500.00)
        assertThat(lines.get(0).get("account_code")).isEqualTo("2100");
        assertThat((BigDecimal) lines.get(0).get("debit_amount")).isEqualByComparingTo("2500.00");
        assertThat((BigDecimal) lines.get(0).get("credit_amount")).isEqualByComparingTo("0.00");

        // Line 2: Credit 1100 (2500.00)
        assertThat(lines.get(1).get("account_code")).isEqualTo("1100");
        assertThat((BigDecimal) lines.get(1).get("debit_amount")).isEqualByComparingTo("0.00");
        assertThat((BigDecimal) lines.get(1).get("credit_amount")).isEqualByComparingTo("2500.00");
    }

    @Test
    @DisplayName("R & S. No additional room revenue (4000) or cash/bank movement (1010/1020) posted")
    void testRS_NoRevenueOrBankMovement() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        // Record balances before application
        BigDecimal revenueBefore = appJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(credit_amount - debit_amount), 0.00) FROM finance_journal_lines jl JOIN finance_accounts a ON jl.account_id = a.id WHERE a.account_code = '4000' AND jl.property_id = ?",
                BigDecimal.class, testPropertyA.getId()
        );
        BigDecimal cashBefore = appJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(debit_amount - credit_amount), 0.00) FROM finance_journal_lines jl JOIN finance_accounts a ON jl.account_id = a.id WHERE a.account_code IN ('1010', '1020') AND jl.property_id = ?",
                BigDecimal.class, testPropertyA.getId()
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("2000.00"));
        depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-RS", req);

        BigDecimal revenueAfter = appJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(credit_amount - debit_amount), 0.00) FROM finance_journal_lines jl JOIN finance_accounts a ON jl.account_id = a.id WHERE a.account_code = '4000' AND jl.property_id = ?",
                BigDecimal.class, testPropertyA.getId()
        );
        BigDecimal cashAfter = appJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(debit_amount - credit_amount), 0.00) FROM finance_journal_lines jl JOIN finance_accounts a ON jl.account_id = a.id WHERE a.account_code IN ('1010', '1020') AND jl.property_id = ?",
                BigDecimal.class, testPropertyA.getId()
        );

        assertThat(revenueAfter).isEqualByComparingTo(revenueBefore);
        assertThat(cashAfter).isEqualByComparingTo(cashBefore);
    }

    @Test
    @DisplayName("T & U. Original receipt and earned charges remain completely unchanged")
    void testTU_OriginalReceiptAndChargesUnchanged() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("1500.00"));
        depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-TU", req);

        // Verify receipt in DB is still 3000.00 and POSTED
        var receiptInDb = advanceReceiptService.getAdvanceReceiptsForFolio(fixture.folio.getId()).get(0);
        assertThat(receiptInDb.getAmount()).isEqualByComparingTo("3000.00");
        assertThat(receiptInDb.getStatus()).isEqualTo(AdvanceReceiptStatus.POSTED);

        // Verify earned charge in DB is still 3500.00 and POSTED
        var chargesInDb = chargeService.getEarnedChargesForFolio(fixture.folio.getId()).get(0);
        assertThat(chargesInDb.getAmount()).isEqualByComparingTo("3500.00");
    }

    @Test
    @DisplayName("W. Immutable application history (cannot update or delete deposit applications)")
    void testW_ImmutableApplicationHistory() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("1500.00"));
        DepositApplicationResponse resp = depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-W", req);

        // Attempt direct SQL deletion -> blocked by trigger
        assertThatThrownBy(() -> {
            createAdminJdbcTemplate().update("DELETE FROM guest_deposit_applications WHERE id = ?", resp.getId());
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Financial integrity violation: Deposit applications cannot be deleted");

        // Attempt direct SQL update of amount -> blocked by trigger
        assertThatThrownBy(() -> {
            createAdminJdbcTemplate().update("UPDATE guest_deposit_applications SET amount = 2500.00 WHERE id = ?", resp.getId());
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Financial audit attributes of deposit applications are strictly immutable");
    }

    @Test
    @DisplayName("X & Y. Multi-folio isolation and comprehensive GL reconciliation")
    void testXY_MultiFolioIsolationAndGlReconciliation() {
        // Folio 1: 7000.00 earned, 5000.00 deposit, apply 3000.00
        FolioFixture f1 = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 2, new BigDecimal("5000.00")
        );
        DepositApplicationRequest req1 = new DepositApplicationRequest();
        req1.setAdvanceReceiptId(f1.receipt.getId());
        req1.setAmount(new BigDecimal("3000.00"));
        depositApplicationService.applyDeposit(f1.folio.getId(), "KEY-XY-1", req1);

        // Folio 2: 4000.00 earned, 4000.00 deposit, apply 4000.00
        FolioFixture f2 = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("4000.00"), 1, new BigDecimal("4000.00"), testRoom102
        );
        DepositApplicationRequest req2 = new DepositApplicationRequest();
        req2.setAdvanceReceiptId(f2.receipt.getId());
        req2.setAmount(new BigDecimal("4000.00"));
        depositApplicationService.applyDeposit(f2.folio.getId(), "KEY-XY-2", req2);

        // Summary for Folio 1:
        // Earned: 7000, Deposit: 5000, Applied: 3000
        // Outstanding AR: 7000 - 3000 = 4000
        // Unapplied Deposit: 5000 - 3000 = 2000
        // Folio GL 1100: 7000 debits - 3000 credits = 4000
        // Folio GL 2100: 5000 credits - 3000 debits = 2000
        FolioFinancialSummaryResponse s1 = chargeService.getFolioFinancialSummary(f1.folio.getId());
        assertThat(s1.getActualOutstandingReceivable()).isEqualByComparingTo("4000.00");
        assertThat(s1.getUnappliedDepositLiability()).isEqualByComparingTo("2000.00");
        assertThat(s1.getHypotheticalSettlementRemaining()).isEqualByComparingTo("2000.00");
        assertThat(s1.getFolioLedgerGuestArBalance()).isEqualByComparingTo("4000.00");
        assertThat(s1.getFolioLedgerAdvanceDepositsBalance()).isEqualByComparingTo("2000.00");
        assertThat(s1.isFolioSubledgerReconciled()).isTrue();

        // Property-wide totals:
        // Total AR = (7000 + 4000) - (3000 + 4000) = 11000 - 7000 = 4000
        // Total Deposits = (5000 + 4000) - (3000 + 4000) = 9000 - 7000 = 2000
        assertThat(s1.getPropertyLedgerGuestArBalance()).isEqualByComparingTo("4000.00");
        assertThat(s1.getPropertyLedgerAdvanceDepositsBalance()).isEqualByComparingTo("2000.00");
        assertThat(s1.isPropertyLedgerReconciled()).isTrue();

        // Summary for Folio 2:
        // Earned: 4000, Deposit: 4000, Applied: 4000
        // Outstanding AR: 0
        // Unapplied Deposit: 0
        FolioFinancialSummaryResponse s2 = chargeService.getFolioFinancialSummary(f2.folio.getId());
        assertThat(s2.getActualOutstandingReceivable()).isEqualByComparingTo("0.00");
        assertThat(s2.getUnappliedDepositLiability()).isEqualByComparingTo("0.00");
        assertThat(s2.getHypotheticalSettlementRemaining()).isEqualByComparingTo("0.00");
        assertThat(s2.getFolioLedgerGuestArBalance()).isEqualByComparingTo("0.00");
        assertThat(s2.getFolioLedgerAdvanceDepositsBalance()).isEqualByComparingTo("0.00");
        assertThat(s2.isFolioSubledgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("V. Full transaction rollback: no application or journal entry committed on failure")
    void testV_FullTransactionRollback() {
        FolioFixture fixture = createFolioWithEarnedChargesAndAdvanceReceipt(
                new BigDecimal("3500.00"), 1, new BigDecimal("3000.00")
        );

        long appCountBefore = depositAppRepository.count();
        long journalCountBefore = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE source_type = 'DEPOSIT_APPLICATION'", Long.class
        );

        DepositApplicationRequest req = new DepositApplicationRequest();
        req.setAdvanceReceiptId(fixture.receipt.getId());
        req.setAmount(new BigDecimal("99999.00")); // will fail validation

        assertThatThrownBy(() -> depositApplicationService.applyDeposit(fixture.folio.getId(), "KEY-FAIL-V", req))
                .isInstanceOf(BusinessValidationException.class);

        long appCountAfter = depositAppRepository.count();
        long journalCountAfter = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE source_type = 'DEPOSIT_APPLICATION'", Long.class
        );

        assertThat(appCountAfter).isEqualTo(appCountBefore);
        assertThat(journalCountAfter).isEqualTo(journalCountBefore);
    }

    @Test
    @DisplayName("Z. Complete lifecycle compatibility across V16 Advance, V17 Room-Charge, and V18 Deposit Application")
    void testZ_LifecycleCompatibilityV16V17V18() {
        // Step 1: V16 Advance receipt of 5000.00
        LocalDate checkIn = today.minusDays(2);
        LocalDate checkOut = today;
        Reservation res = createReservationFixture(testPropertyA.getId(), checkIn, checkOut, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.RELEASED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        AdvanceReceiptCreateRequest payReq = new AdvanceReceiptCreateRequest();
        payReq.setAmount(new BigDecimal("5000.00"));
        payReq.setPaymentMethod(PaymentMethod.BANK_TRANSFER);
        payReq.setExternalReference("NEFT-Z-101");
        payReq.setVerified(true);
        payReq.setVerificationNotes("Bank statement verified");
        AdvanceReceiptResponse receipt = advanceReceiptService.recordAdvanceReceipt(folio.getId(), "KEY-Z-PAY", payReq);

        // Step 2: V17 Room charge posting of 2 nights = 7000.00
        EarnedChargePostRequest chgReq = new EarnedChargePostRequest();
        chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-Z-CHG", chgReq);

        // Step 3: V18 Deposit application of full 5000.00
        DepositApplicationRequest appReq = new DepositApplicationRequest();
        appReq.setAdvanceReceiptId(receipt.getId());
        appReq.setAmount(new BigDecimal("5000.00"));
        DepositApplicationResponse appResp = depositApplicationService.applyDeposit(folio.getId(), "KEY-Z-APP", appReq);

        assertThat(appResp.getStatus()).isEqualTo(DepositApplicationStatus.POSTED);

        // Verify that all 3 journal entries for this folio are in balance
        List<Map<String, Object>> entries = appJdbcTemplate.queryForList("""
                SELECT entry_number, source_type, status, total_amount
                FROM finance_journal_entries
                WHERE reference = ?
                ORDER BY entry_number ASC
                """, folio.getFolioNumber());

        assertThat(entries).hasSize(3);
        assertThat(entries.stream().allMatch(e -> "POSTED".equals(e.get("status")))).isTrue();

        // Verify summary
        FolioFinancialSummaryResponse summary = chargeService.getFolioFinancialSummary(folio.getId());
        assertThat(summary.getPostedEarnedCharges()).isEqualByComparingTo("7000.00");
        assertThat(summary.getAdvanceReceiptsTotal()).isEqualByComparingTo("5000.00");
        assertThat(summary.getDepositApplicationsTotal()).isEqualByComparingTo("5000.00");
        assertThat(summary.getActualOutstandingReceivable()).isEqualByComparingTo("2000.00");
        assertThat(summary.getUnappliedDepositLiability()).isEqualByComparingTo("0.00");
        assertThat(summary.getHypotheticalSettlementRemaining()).isEqualByComparingTo("2000.00");
        assertThat(summary.isFolioSubledgerReconciled()).isTrue();
        assertThat(summary.isPropertyLedgerReconciled()).isTrue();
    }

    private record FolioFixture(FolioResponse folio, AdvanceReceiptResponse receipt, Reservation reservation) {}

    private FolioFixture createFolioWithEarnedChargesAndAdvanceReceipt(
            BigDecimal unitPrice, int nights, BigDecimal advanceAmount
    ) {
        return createFolioWithEarnedChargesAndAdvanceReceipt(unitPrice, nights, advanceAmount, testRoom101);
    }

    private FolioFixture createFolioWithEarnedChargesAndAdvanceReceipt(
            BigDecimal unitPrice, int nights, BigDecimal advanceAmount, Room room
    ) {
        LocalDate checkIn = today.minusDays(nights);
        LocalDate checkOut = today;
        Reservation res = createReservationFixture(testPropertyA.getId(), checkIn, checkOut, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), unitPrice, ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), room.getId(), checkIn, checkOut, RoomAssignmentStatus.RELEASED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // 1. Record advance receipt
        AdvanceReceiptCreateRequest payReq = new AdvanceReceiptCreateRequest();
        payReq.setAmount(advanceAmount);
        payReq.setPaymentMethod(PaymentMethod.UPI);
        payReq.setExternalReference("UPI-ADV-" + UUID.randomUUID().toString().substring(0, 8));
        payReq.setVerified(true);
        payReq.setVerificationNotes("HDFC SMS verified credit");
        AdvanceReceiptResponse receipt = advanceReceiptService.recordAdvanceReceipt(folio.getId(), "KEY-PAY-" + UUID.randomUUID(), payReq);

        // 2. Post earned accommodation charges
        EarnedChargePostRequest chgReq = new EarnedChargePostRequest();
        chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-CHG-" + UUID.randomUUID(), chgReq);

        return new FolioFixture(folio, receipt, res);
    }

    private FolioFixture createFolioAtPropertyB(BigDecimal advanceAmount) {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today;
        Reservation res = createReservationFixture(testPropertyB.getId(), checkIn, checkOut, ReservationStatus.CHECKED_IN);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        AdvanceReceiptCreateRequest payReq = new AdvanceReceiptCreateRequest();
        payReq.setAmount(advanceAmount);
        payReq.setPaymentMethod(PaymentMethod.CASH);
        payReq.setVerified(true);
        AdvanceReceiptResponse receipt = advanceReceiptService.recordAdvanceReceipt(folio.getId(), "KEY-PAY-B-" + UUID.randomUUID(), payReq);

        return new FolioFixture(folio, receipt, res);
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

    private Room createPhysicalRoom(UUID propId, UUID roomTypeId, String roomNumber) {
        Room r = new Room();
        r.setPropertyId(propId);
        r.setRoomTypeId(roomTypeId);
        r.setRoomNumber(roomNumber);
        r.setFloor("1");
        r.setBaseOccupancy(2);
        r.setMaxOccupancy(3);
        r.setActive(true);
        return roomRepository.saveAndFlush(r);
    }

    private Reservation createReservationFixture(UUID propertyId, LocalDate checkIn, LocalDate checkOut, ReservationStatus status) {
        Reservation r = new Reservation();
        r.setPropertyId(propertyId);
        r.setPrimaryGuestId(testGuest.getId());
        r.setBookingSourceId(directBookingSourceId);
        r.setCheckInDate(checkIn);
        r.setCheckOutDate(checkOut);
        r.setAdults(2);
        r.setChildren(0);
        r.setInfants(0);
        r.setStatus(status);
        r.setCheckoutDue(false);
        return reservationRepository.saveAndFlush(r);
    }

    private ReservationRoom createReservationRoomFixture(UUID resId, UUID roomTypeId, BigDecimal unitPrice, ReservationRoomStatus status) {
        ReservationRoom rr = new ReservationRoom();
        rr.setReservationId(resId);
        rr.setRoomTypeId(roomTypeId);
        rr.setQuantity(1);
        rr.setCancelledQuantity(0);
        rr.setUnitPrice(unitPrice);
        rr.setSubtotal(unitPrice.multiply(BigDecimal.valueOf(2)));
        rr.setStatus(status);
        return reservationRoomRepository.saveAndFlush(rr);
    }

    private RoomAssignment assignRoomFixture(UUID resRoomId, UUID roomId, LocalDate from, LocalDate to, RoomAssignmentStatus status) {
        RoomAssignment ra = new RoomAssignment();
        ra.setReservationRoomId(resRoomId);
        ra.setRoomId(roomId);
        ra.setAssignedFrom(from);
        ra.setAssignedUntil(to);
        ra.setStatus(status);
        return roomAssignmentRepository.saveAndFlush(ra);
    }

    private void setupSecurityContext(UUID staffId, String email) {
        AuthenticatedStaffPrincipal principal = new AuthenticatedStaffPrincipal(staffId, email, "Test", "Staff");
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
