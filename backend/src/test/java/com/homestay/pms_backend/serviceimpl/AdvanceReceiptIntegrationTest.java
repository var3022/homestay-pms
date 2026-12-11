package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.request.ReservationCreateRequest;
import com.homestay.pms_backend.dto.request.ReservationRoomCreateRequest;
import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.dto.response.ReservationResponse;
import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Guest;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.AdvanceReceiptStatus;
import com.homestay.pms_backend.enums.IdentityDocumentType;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.repository.BookingSourceRepository;
import com.homestay.pms_backend.repository.GuestAdvanceReceiptRepository;
import com.homestay.pms_backend.repository.GuestRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.service.AdvanceReceiptService;
import com.homestay.pms_backend.service.FinanceReportingService;
import com.homestay.pms_backend.service.FolioService;
import com.homestay.pms_backend.service.ReservationService;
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

import java.math.BigDecimal;
import java.time.LocalDate;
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
@DisplayName("Step 3.4.3.13B.4A: V16 Guest Advance Receipts and Atomic Ledger Posting Integration Tests")
class AdvanceReceiptIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private AdvanceReceiptService advanceReceiptService;

    @Autowired
    private FinanceReportingService financeReportingService;

    @Autowired
    private FolioService folioService;

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomTypeRepository roomTypeRepository;

    @Autowired
    private GuestRepository guestRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private BookingSourceRepository bookingSourceRepository;

    @Autowired
    private GuestAdvanceReceiptRepository guestAdvanceReceiptRepository;

    @Autowired
    private JdbcTemplate appJdbcTemplate;

    private Property testPropertyA;
    private Property testPropertyB;
    private Guest testGuest;
    private RoomType testRoomTypeA;
    private Reservation testReservation;
    private FolioResponse testFolio;
    private UUID directBookingSourceId;

    private final List<UUID> createdPropertyIds = new ArrayList<>();
    private final List<UUID> createdGuestIds = new ArrayList<>();

    private JdbcTemplate createAdminJdbcTemplate() {
        DriverManagerDataSource adminDs = new DriverManagerDataSource();
        adminDs.setDriverClassName("org.postgresql.Driver");
        adminDs.setUrl(environment.getProperty("TEST_FLYWAY_URL", "jdbc:postgresql://localhost:5433/v7_disposable_db"));
        adminDs.setUsername(environment.getProperty("TEST_FLYWAY_USER", "pms_admin"));
        adminDs.setPassword(environment.getProperty("TEST_FLYWAY_PASSWORD", "disposable_pass"));
        return new JdbcTemplate(adminDs);
    }

    @BeforeEach
    void setUp() {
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

        // Initialize finances for Property A
        createAdminJdbcTemplate().execute(
                "SELECT fn_initialize_property_finances('" + testPropertyA.getId() + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + LocalDate.now().withDayOfMonth(1) + "'::DATE)"
        );

        testGuest = new Guest();
        testGuest.setName("Vikram Malhotra");
        testGuest.setPhone("+919876543210");
        testGuest.setEmail("vikram-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com");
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

        testRoomTypeA = new RoomType();
        testRoomTypeA.setPropertyId(testPropertyA.getId());
        testRoomTypeA.setName("Pine Valley Deluxe");
        testRoomTypeA.setCode("PVD-" + UUID.randomUUID().toString().substring(0, 4));
        testRoomTypeA.setCategory(RoomTypeCategory.SUITE);
        testRoomTypeA.setBaseOccupancy(2);
        testRoomTypeA.setMaxOccupancy(3);
        testRoomTypeA.setActive(true);
        testRoomTypeA = roomTypeRepository.saveAndFlush(testRoomTypeA);

        createPhysicalRoom(testPropertyA.getId(), testRoomTypeA.getId(), "Deluxe-201");

        ReservationCreateRequest req = new ReservationCreateRequest();
        req.setPropertyId(testPropertyA.getId());
        req.setPrimaryGuestId(testGuest.getId());
        req.setBookingSourceId(directBookingSourceId);
        req.setCheckInDate(LocalDate.now().plusDays(3));
        req.setCheckOutDate(LocalDate.now().plusDays(6));
        req.setAdults(2);

        ReservationRoomCreateRequest roomReq = new ReservationRoomCreateRequest();
        roomReq.setRoomTypeId(testRoomTypeA.getId());
        roomReq.setQuantity(1);
        roomReq.setUnitPrice(new BigDecimal("4000.00"));
        req.setReservationRooms(List.of(roomReq));

        ReservationResponse resResp = reservationService.createReservation(req);
        testReservation = reservationRepository.findById(resResp.getId()).orElseThrow();

        testFolio = folioService.getOrCreateFolioForReservation(testReservation.getId());
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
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

    private void createPhysicalRoom(UUID propId, UUID roomTypeId, String roomNumber) {
        createAdminJdbcTemplate().update(
                "INSERT INTO rooms (id, property_id, room_type_id, room_number, floor, status, is_active) " +
                        "VALUES (gen_random_uuid(), ?, ?, ?, 1, 'AVAILABLE', true)",
                propId, roomTypeId, roomNumber
        );
    }

    private void setupSecurityContext(UUID staffId, String email) {
        AuthenticatedStaffPrincipal principal = new AuthenticatedStaffPrincipal(staffId, email, "Test", "Staff");
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        SecurityContextHolder.setContext(context);
    }

    @Test
    @DisplayName("1. One cash advance receipt posts atomically to V7 general ledger")
    void test1_CashAdvanceReceiptPostsAtomically() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("5000.00"));

        String idempotencyKey = UUID.randomUUID().toString();
        AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), idempotencyKey, req);

        assertThat(resp).isNotNull();
        assertThat(resp.getReceiptNumber()).startsWith("REC-LV-");
        assertThat(resp.getStatus()).isEqualTo(AdvanceReceiptStatus.POSTED);
        assertThat(resp.getVerificationMode()).isEqualTo(PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED);
        assertThat(resp.getAmount()).isEqualByComparingTo(new BigDecimal("5000.00"));
        assertThat(resp.getCurrency()).isEqualTo("INR");
        assertThat(resp.getDebitAccountCode()).isEqualTo("1010"); // Cash on Hand
        assertThat(resp.getCreditAccountCode()).isEqualTo("2100"); // Advance Guest Deposits
        assertThat(resp.getJournalEntryNumber()).startsWith("JE-LV-");

        // Verify V7 journal entry
        Map<String, Object> je = appJdbcTemplate.queryForMap(
                "SELECT * FROM finance_journal_entries WHERE id = ?", resp.getJournalEntryId()
        );
        assertThat(je.get("status")).isEqualTo("POSTED");
        assertThat(je.get("entry_type")).isEqualTo("STANDARD");
        assertThat(new BigDecimal(je.get("total_amount").toString())).isEqualByComparingTo(new BigDecimal("5000.00"));
        assertThat(je.get("currency")).isEqualTo("INR");

        // Verify journal lines
        List<Map<String, Object>> lines = appJdbcTemplate.queryForList(
                "SELECT jl.*, a.account_code FROM finance_journal_lines jl " +
                        "JOIN finance_accounts a ON a.id = jl.account_id " +
                        "WHERE jl.journal_entry_id = ? ORDER BY jl.line_number ASC",
                resp.getJournalEntryId()
        );
        assertThat(lines).hasSize(2);

        // Line 1: Debit 1010
        assertThat(lines.get(0).get("line_number")).isEqualTo(1);
        assertThat(lines.get(0).get("account_code")).isEqualTo("1010");
        assertThat(new BigDecimal(lines.get(0).get("debit_amount").toString())).isEqualByComparingTo(new BigDecimal("5000.00"));
        assertThat(new BigDecimal(lines.get(0).get("credit_amount").toString())).isEqualByComparingTo(BigDecimal.ZERO);

        // Line 2: Credit 2100
        assertThat(lines.get(1).get("line_number")).isEqualTo(2);
        assertThat(lines.get(1).get("account_code")).isEqualTo("2100");
        assertThat(new BigDecimal(lines.get(1).get("debit_amount").toString())).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(new BigDecimal(lines.get(1).get("credit_amount").toString())).isEqualByComparingTo(new BigDecimal("5000.00"));

        // Verify ledger invariant: Advance deposit liability increased
        BigDecimal advanceDepositBalance = appJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(credit_amount) - SUM(debit_amount), 0.00) FROM finance_journal_lines " +
                        "WHERE property_id = ? AND account_id = ?",
                BigDecimal.class, testPropertyA.getId(), resp.getCreditAccountId()
        );
        assertThat(advanceDepositBalance).isEqualByComparingTo(new BigDecimal("5000.00"));

        // Verify ledger invariant: Room revenue (Account 4000) remains unchanged (0.00)
        BigDecimal roomRevenueBalance = appJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(credit_amount) - SUM(debit_amount), 0.00) FROM finance_journal_lines jl " +
                        "JOIN finance_accounts a ON a.id = jl.account_id " +
                        "WHERE jl.property_id = ? AND a.account_code = '4000'",
                BigDecimal.class, testPropertyA.getId()
        );
        assertThat(roomRevenueBalance).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("2. One verified UPI advance receipt posts atomically to V7 general ledger (Debit 1020, Credit 2100)")
    void test2_VerifiedUpiAdvanceReceiptPostsAtomically() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.UPI);
        req.setAmount(new BigDecimal("3500.00"));
        req.setExternalReference("UPI-HDFC-9911223344");
        req.setVerified(true);
        req.setVerificationNotes("Confirmed in netbanking credit alert");

        String idempotencyKey = UUID.randomUUID().toString();
        AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), idempotencyKey, req);

        assertThat(resp.getStatus()).isEqualTo(AdvanceReceiptStatus.POSTED);
        assertThat(resp.getVerificationMode()).isEqualTo(PaymentVerificationMode.MANUAL_STAFF_ATTESTATION);
        assertThat(resp.getDebitAccountCode()).isEqualTo("1020"); // Operating Bank Account
        assertThat(resp.getCreditAccountCode()).isEqualTo("2100"); // Advance Guest Deposits
        assertThat(resp.getExternalReference()).isEqualTo("UPI-HDFC-9911223344");
        assertThat(resp.getVerifiedAt()).isNotNull();
        assertThat(resp.getVerificationNotes()).isEqualTo("Confirmed in netbanking credit alert");

        // Verify Bank Account 1020 debited
        List<Map<String, Object>> lines = appJdbcTemplate.queryForList(
                "SELECT jl.*, a.account_code FROM finance_journal_lines jl " +
                        "JOIN finance_accounts a ON a.id = jl.account_id " +
                        "WHERE jl.journal_entry_id = ? ORDER BY jl.line_number ASC",
                resp.getJournalEntryId()
        );
        assertThat(lines.get(0).get("account_code")).isEqualTo("1020");
        assertThat(new BigDecimal(lines.get(0).get("debit_amount").toString())).isEqualByComparingTo(new BigDecimal("3500.00"));
    }

    @Test
    @DisplayName("3. One bank-transfer advance receipt posts atomically to V7 general ledger")
    void test3_BankTransferAdvanceReceiptPostsAtomically() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.BANK_TRANSFER);
        req.setAmount(new BigDecimal("12000.00"));
        req.setExternalReference("NEFT-ICICI-44556677");
        req.setVerified(true);
        req.setVerificationNotes("Bank account statement line item matched");

        String idempotencyKey = UUID.randomUUID().toString();
        AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), idempotencyKey, req);

        assertThat(resp.getStatus()).isEqualTo(AdvanceReceiptStatus.POSTED);
        assertThat(resp.getVerificationMode()).isEqualTo(PaymentVerificationMode.MANUAL_STAFF_ATTESTATION);
        assertThat(resp.getDebitAccountCode()).isEqualTo("1020"); // Operating Bank Account
        assertThat(resp.getCreditAccountCode()).isEqualTo("2100");
        assertThat(resp.getAmount()).isEqualByComparingTo(new BigDecimal("12000.00"));
    }

    @Test
    @DisplayName("4. Exactly balanced ledger entry (Sum of debits == Sum of credits)")
    void test4_ExactlyBalancedLedgerEntry() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("8250.50"));

        AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(
                testFolio.getId(), UUID.randomUUID().toString(), req
        );

        Map<String, Object> sums = appJdbcTemplate.queryForMap(
                "SELECT SUM(debit_amount) as total_debit, SUM(credit_amount) as total_credit " +
                        "FROM finance_journal_lines WHERE journal_entry_id = ?",
                resp.getJournalEntryId()
        );

        assertThat(new BigDecimal(sums.get("total_debit").toString())).isEqualByComparingTo(new BigDecimal("8250.50"));
        assertThat(new BigDecimal(sums.get("total_credit").toString())).isEqualByComparingTo(new BigDecimal("8250.50"));
    }

    @Test
    @DisplayName("5. Duplicate request replay returns original receipt without re-posting")
    void test5_DuplicateRequestReplay() {
        String idempotencyKey = UUID.randomUUID().toString();

        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("4000.00"));

        AdvanceReceiptResponse first = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), idempotencyKey, req);
        AdvanceReceiptResponse second = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), idempotencyKey, req);

        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(second.getReceiptNumber()).isEqualTo(first.getReceiptNumber());
        assertThat(second.getJournalEntryId()).isEqualTo(first.getJournalEntryId());

        // Verify exactly one receipt in database
        Integer receiptCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM guest_advance_receipts WHERE property_id = ? AND idempotency_key = ?",
                Integer.class, testPropertyA.getId(), idempotencyKey
        );
        assertThat(receiptCount).isEqualTo(1);

        // Verify exactly one journal entry in database
        Integer jeCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM finance_journal_entries WHERE property_id = ? AND idempotency_key = ?",
                Integer.class, testPropertyA.getId(), idempotencyKey
        );
        assertThat(jeCount).isEqualTo(1);
    }

    @Test
    @DisplayName("6. Concurrent duplicate requests with same idempotency key are race-condition safe")
    void test6_ConcurrentDuplicateRequestsSafe() throws InterruptedException {
        String sharedKey = UUID.randomUUID().toString();
        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch = new CountDownLatch(threads);

        List<AdvanceReceiptResponse> responses = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("2000.00"));

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), sharedKey, req);
                    responses.add(resp);
                } catch (Throwable t) {
                    errors.add(t);
                } finally {
                    endLatch.countDown();
                }
            });
        }

        readyLatch.await(5, TimeUnit.SECONDS);
        startLatch.countDown();
        boolean completed = endLatch.await(10, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(completed).isTrue();
        assertThat(errors).as("No concurrent caller should fail with 500 error").isEmpty();
        assertThat(responses).hasSize(threads);

        UUID expectedReceiptId = responses.get(0).getId();
        UUID expectedJournalId = responses.get(0).getJournalEntryId();

        for (AdvanceReceiptResponse r : responses) {
            assertThat(r.getId()).isEqualTo(expectedReceiptId);
            assertThat(r.getJournalEntryId()).isEqualTo(expectedJournalId);
        }

        // Verify exactly one receipt in database
        Integer receiptCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM guest_advance_receipts WHERE idempotency_key = ?",
                Integer.class, sharedKey
        );
        assertThat(receiptCount).isEqualTo(1);

        // Verify exactly one journal entry in database
        Integer jeCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM finance_journal_entries WHERE idempotency_key = ?",
                Integer.class, sharedKey
        );
        assertThat(jeCount).isEqualTo(1);
    }

    @Test
    @DisplayName("7. Same idempotency key with altered amount is rejected with 409 Conflict")
    void test7_AlteredPayloadWithSameKeyRejected() {
        String idempotencyKey = UUID.randomUUID().toString();

        AdvanceReceiptCreateRequest req1 = new AdvanceReceiptCreateRequest();
        req1.setPaymentMethod(PaymentMethod.CASH);
        req1.setAmount(new BigDecimal("3000.00"));
        advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), idempotencyKey, req1);

        AdvanceReceiptCreateRequest req2 = new AdvanceReceiptCreateRequest();
        req2.setPaymentMethod(PaymentMethod.CASH);
        req2.setAmount(new BigDecimal("5000.00")); // Altered amount!

        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), idempotencyKey, req2))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("already used with a different request payload");
    }

    @Test
    @DisplayName("8. Invalid payment amount (0.00 or negative) rejected with BusinessValidationException")
    void test8_InvalidPaymentAmountRejected() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(BigDecimal.ZERO);

        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Payment amount must be strictly greater than 0.00");

        req.setAmount(new BigDecimal("-100.00"));
        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Payment amount must be strictly greater than 0.00");
    }

    @Test
    @DisplayName("9. Unverified UPI payment rejected from posting")
    void test9_UnverifiedUpiPaymentRejected() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.UPI);
        req.setAmount(new BigDecimal("2500.00"));
        req.setExternalReference("UPI-UTR-9999");
        req.setVerified(false); // Not verified!

        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("must be explicitly verified against bank credit before posting");

        // Missing UTR
        req.setVerified(true);
        req.setExternalReference(null);
        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("External transaction reference");
    }

    @Test
    @DisplayName("10. Closed accounting period rejects advance receipt posting")
    void test10_ClosedAccountingPeriodRejectsPosting() {
        // Close the accounting period for Property A with required audit metadata
        createAdminJdbcTemplate().update(
                "UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP, closed_by = 'TEST' WHERE property_id = ?",
                testPropertyA.getId()
        );

        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("1500.00"));

        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No OPEN accounting period found");
    }

    @Test
    @DisplayName("11. Audit events created across both guest folio and general ledger audit trails")
    void test11_AuditEventsCreatedAcrossBothSubsystems() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("6000.00"));

        AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(
                testFolio.getId(), UUID.randomUUID().toString(), req
        );

        // 1. Check guest_folio_audit_events
        Integer folioAuditCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM guest_folio_audit_events WHERE folio_id = ? AND action_type = 'ADVANCE_RECEIPT_POSTED'",
                Integer.class, testFolio.getId()
        );
        assertThat(folioAuditCount).isGreaterThanOrEqualTo(1);

        // 2. Check finance_audit_events
        Integer financeAuditCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM finance_audit_events WHERE property_id = ? AND event_type = 'JOURNAL_ENTRY_POSTED' AND aggregate_id = ?",
                Integer.class, testPropertyA.getId(), resp.getJournalEntryId()
        );
        assertThat(financeAuditCount).isEqualTo(1);
    }

    @Test
    @DisplayName("12. Advance receipt immutability enforced by trigger (Zero UPDATE or DELETE allowed)")
    void test12_AdvanceReceiptImmutabilityEnforcedByTrigger() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("4500.00"));

        AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(
                testFolio.getId(), UUID.randomUUID().toString(), req
        );

        // 1. Runtime role pms_app is denied DELETE at role privilege layer
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "DELETE FROM guest_advance_receipts WHERE id = ?", resp.getId()
        )).isInstanceOf(DataAccessException.class);

        // 2. Admin role pms_admin with DELETE privileges is blocked by database trigger
        assertThatThrownBy(() -> createAdminJdbcTemplate().update(
                "DELETE FROM guest_advance_receipts WHERE id = ?", resp.getId()
        )).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Advance receipts cannot be deleted");

        // Direct SQL UPDATE of amount must fail
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE guest_advance_receipts SET amount = 9999.00 WHERE id = ?", resp.getId()
        )).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Posted advance receipt fields are immutable");

        // Direct SQL UPDATE of payment_method must fail
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE guest_advance_receipts SET payment_method = 'UPI' WHERE id = ?", resp.getId()
        )).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Posted advance receipt fields are immutable");
    }

    @Test
    @DisplayName("13. Folio draft charges and reservation accommodation subtotal remain untouched")
    void test13_FolioDraftChargesAndSubtotalUntouched() {
        BigDecimal initialAccommodationSubtotal = testFolio.getCurrentAccommodationSubtotal();
        BigDecimal initialEstimatedCharges = testFolio.getEstimatedCharges();

        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("3000.00"));

        advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req);

        FolioResponse updatedFolio = folioService.getFolioById(testFolio.getId());
        assertThat(updatedFolio.getCurrentAccommodationSubtotal()).isEqualByComparingTo(initialAccommodationSubtotal);
        assertThat(updatedFolio.getEstimatedCharges()).isEqualByComparingTo(initialEstimatedCharges);
    }

    @Test
    @DisplayName("14. Chronological history of advance receipts retrieved for folio")
    void test14_ChronologicalAdvanceReceiptHistoryRetrieved() {
        AdvanceReceiptCreateRequest req1 = new AdvanceReceiptCreateRequest();
        req1.setPaymentMethod(PaymentMethod.CASH);
        req1.setAmount(new BigDecimal("2000.00"));
        advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req1);

        AdvanceReceiptCreateRequest req2 = new AdvanceReceiptCreateRequest();
        req2.setPaymentMethod(PaymentMethod.UPI);
        req2.setAmount(new BigDecimal("3000.00"));
        req2.setExternalReference("UTR-HIST-123");
        req2.setVerified(true);
        req2.setVerificationNotes("Bank SMS alert confirmed");
        advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req2);

        List<AdvanceReceiptResponse> receipts = advanceReceiptService.getAdvanceReceiptsForFolio(testFolio.getId());
        assertThat(receipts).hasSize(2);
        assertThat(receipts.get(0).getAmount()).isEqualByComparingTo(new BigDecimal("2000.00"));
        assertThat(receipts.get(0).getPaymentMethod()).isEqualTo(PaymentMethod.CASH);
        assertThat(receipts.get(1).getAmount()).isEqualByComparingTo(new BigDecimal("3000.00"));
        assertThat(receipts.get(1).getPaymentMethod()).isEqualTo(PaymentMethod.UPI);
    }

    @Test
    @DisplayName("15. Durable financial idempotency survives when api_idempotency_keys is purged")
    void test15_DurableIdempotencySurvivesHttpKeyPurge() {
        String key = UUID.randomUUID().toString();
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("4500.00"));

        AdvanceReceiptResponse firstResp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), key, req);
        assertThat(firstResp).isNotNull();

        // Purge api_idempotency_keys completely (simulating HTTP retention expiry/cleanup)
        createAdminJdbcTemplate().execute("DELETE FROM api_idempotency_keys");

        // Identical retry must return original receipt without creating new receipt or journal entry
        AdvanceReceiptResponse replayResp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), key, req);
        assertThat(replayResp.getId()).isEqualTo(firstResp.getId());
        assertThat(replayResp.getReceiptNumber()).isEqualTo(firstResp.getReceiptNumber());
        assertThat(replayResp.getJournalEntryId()).isEqualTo(firstResp.getJournalEntryId());

        // Verify counts remain exactly 1
        Integer receiptCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM guest_advance_receipts WHERE idempotency_key = ?",
                Integer.class, key
        );
        assertThat(receiptCount).isEqualTo(1);

        Integer jeCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM finance_journal_entries WHERE idempotency_key = ?",
                Integer.class, key
        );
        assertThat(jeCount).isEqualTo(1);

        // Altered payload with same key must still be rejected even after api_idempotency_keys is purged
        AdvanceReceiptCreateRequest alteredReq = new AdvanceReceiptCreateRequest();
        alteredReq.setPaymentMethod(PaymentMethod.CASH);
        alteredReq.setAmount(new BigDecimal("9999.00"));

        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), key, alteredReq))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("already used with a different request payload");
    }

    @Test
    @DisplayName("16. Mismatched reservation/folio relationship rejected by composite foreign key")
    void test16_MismatchedReservationFolioRejectedByCompositeConstraint() {
        Guest secondGuest = new Guest();
        secondGuest.setName("Second Guest");
        secondGuest.setPhone("+919876543299");
        secondGuest.setEmail("second-" + UUID.randomUUID().toString().substring(0, 6) + "@example.com");
        secondGuest.setIdType(IdentityDocumentType.PASSPORT);
        secondGuest.setIdNumber("P" + UUID.randomUUID().toString().substring(0, 7));
        secondGuest.setActive(true);
        final Guest savedSecondGuest = guestRepository.saveAndFlush(secondGuest);
        createdGuestIds.add(savedSecondGuest.getId());

        ReservationCreateRequest resReq = new ReservationCreateRequest();
        resReq.setPropertyId(testPropertyA.getId());
        resReq.setPrimaryGuestId(savedSecondGuest.getId());
        resReq.setBookingSourceId(directBookingSourceId);
        resReq.setCheckInDate(LocalDate.now().plusDays(10));
        resReq.setCheckOutDate(LocalDate.now().plusDays(12));
        resReq.setAdults(1);
        ReservationRoomCreateRequest roomReq = new ReservationRoomCreateRequest();
        roomReq.setRoomTypeId(testRoomTypeA.getId());
        roomReq.setQuantity(1);
        roomReq.setUnitPrice(new BigDecimal("3500.00"));
        resReq.setReservationRooms(List.of(roomReq));
        ReservationResponse res2 = reservationService.createReservation(resReq);

        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        UUID fakeReceiptId = UUID.randomUUID();
        UUID debitAccount = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, testPropertyA.getId()
        );
        UUID creditAccount = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '2100'", UUID.class, testPropertyA.getId()
        );

        assertThatThrownBy(() -> adminJdbc.update(
                "INSERT INTO guest_advance_receipts (" +
                        "id, property_id, folio_id, reservation_id, guest_id, receipt_number, payment_method, " +
                        "verification_mode, amount, currency, status, debit_account_id, credit_account_id, journal_entry_id, " +
                        "idempotency_key, request_fingerprint, created_by, updated_by" +
                        ") VALUES (?, ?, ?, ?, ?, 'REC-FAKE-1', 'CASH', 'PHYSICAL_CASH_ACKNOWLEDGED', 1000.00, 'INR', 'POSTED', ?, ?, gen_random_uuid(), 'FAKE-KEY', 'FAKE-FP', 'TEST', 'TEST')",
                fakeReceiptId, testPropertyA.getId(), testFolio.getId(), res2.getId(), savedSecondGuest.getId(),
                debitAccount, creditAccount
        )).isInstanceOf(DataAccessException.class);
    }

    @Test
    @DisplayName("17. Unrelated journal entry reference rejected by database immutability trigger")
    void test17_UnrelatedJournalEntryReferenceRejectedByTrigger() {
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        UUID fakeReceiptId = UUID.randomUUID();
        UUID debitAccount = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, testPropertyA.getId()
        );
        UUID creditAccount = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '2100'", UUID.class, testPropertyA.getId()
        );

        UUID unrelatedJournalId = UUID.randomUUID();

        assertThatThrownBy(() -> adminJdbc.update(
                "INSERT INTO guest_advance_receipts (" +
                        "id, property_id, folio_id, reservation_id, guest_id, receipt_number, payment_method, " +
                        "verification_mode, amount, currency, status, debit_account_id, credit_account_id, journal_entry_id, " +
                        "idempotency_key, request_fingerprint, created_by, updated_by" +
                        ") VALUES (?, ?, ?, ?, ?, 'REC-FAKE-2', 'CASH', 'PHYSICAL_CASH_ACKNOWLEDGED', 1000.00, 'INR', 'POSTED', ?, ?, ?, 'FAKE-KEY-2', 'FAKE-FP-2', 'TEST', 'TEST')",
                fakeReceiptId, testPropertyA.getId(), testFolio.getId(), testFolio.getReservationId(), testFolio.getGuestId(),
                debitAccount, creditAccount, unrelatedJournalId
        )).isInstanceOf(DataAccessException.class);
    }

    @Test
    @DisplayName("18. UPI advance receipt without verification notes is rejected")
    void test18_UpiMissingVerificationNotesRejected() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.UPI);
        req.setAmount(new BigDecimal("2500.00"));
        req.setExternalReference("UTR-UPI-5566");
        req.setVerified(true);
        req.setVerificationNotes(null); // Missing notes

        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Verification notes or evidence reference");
    }

    @Test
    @DisplayName("19. Future payment date rejected with BusinessValidationException")
    void test19_FuturePaymentDateRejected() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("2000.00"));
        req.setPaymentDate(LocalDate.now().plusDays(2)); // Future date!

        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Future-dated advance receipts cannot be posted as received");
    }

    @Test
    @DisplayName("20. Payment date in locked accounting period is rejected")
    void test20_LockedAccountingPeriodDateRejected() {
        LocalDate today = LocalDate.now();
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?",
                java.sql.Date.valueOf(today), testPropertyA.getId()
        );

        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("3000.00"));
        req.setPaymentDate(today);

        assertThatThrownBy(() -> advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("locked accounting period");
    }

    @Test
    @DisplayName("21. Direct status transition from POSTED to VOIDED is blocked by database trigger")
    void test21_StatusTransitionFromPostedToVoidedBlockedByTrigger() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("3500.00"));

        AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req);

        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        assertThatThrownBy(() -> adminJdbc.update("UPDATE guest_advance_receipts SET status = 'VOIDED' WHERE id = ?", resp.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Posted advance receipts cannot be modified or voided directly");
    }

    @Test
    @DisplayName("22. Falsification of verification notes or verified_by is blocked by database trigger")
    void test22_VerificationMetadataModificationBlockedByTrigger() {
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.UPI);
        req.setAmount(new BigDecimal("4000.00"));
        req.setExternalReference("UTR-TAMPER-1");
        req.setVerified(true);
        req.setVerificationNotes("Original bank credit verification");

        AdvanceReceiptResponse resp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), UUID.randomUUID().toString(), req);

        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        assertThatThrownBy(() -> adminJdbc.update("UPDATE guest_advance_receipts SET verification_notes = 'TAMPERED_NOTES' WHERE id = ?", resp.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Posted advance receipt fields are immutable");
    }

    @Test
    @DisplayName("23. Controller returns 201 Created on first post and 200 OK + Idempotent-Replayed on replay")
    void test23_ControllerExactReplayHeaderContract() {
        String key = UUID.randomUUID().toString();
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("6000.00"));

        com.homestay.pms_backend.dto.IdempotentResult<AdvanceReceiptResponse> firstResult =
                advanceReceiptService.recordAdvanceReceiptIdempotent(testFolio.getId(), key, req);
        assertThat(firstResult.replayed()).isFalse();

        com.homestay.pms_backend.dto.IdempotentResult<AdvanceReceiptResponse> replayResult =
                advanceReceiptService.recordAdvanceReceiptIdempotent(testFolio.getId(), key, req);
        assertThat(replayResult.replayed()).isTrue();
        assertThat(replayResult.data().getId()).isEqualTo(firstResult.data().getId());
    }

    @Test
    @DisplayName("24. Replay from different authorized staff returns original receipt without duplicate ledger entries")
    void test24_ReplayFromDifferentAuthorizedStaffReturnsOriginalReceipt() {
        UUID staffAId = UUID.randomUUID();
        setupSecurityContext(staffAId, "receptionist-a@homestay.com");

        String key = UUID.randomUUID().toString();
        AdvanceReceiptCreateRequest req = new AdvanceReceiptCreateRequest();
        req.setPaymentMethod(PaymentMethod.CASH);
        req.setAmount(new BigDecimal("7500.00"));

        AdvanceReceiptResponse firstResp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), key, req);
        assertThat(firstResp).isNotNull();
        assertThat(firstResp.getCreatedBy()).isEqualTo(staffAId.toString());

        // Switch security context to Staff B
        UUID staffBId = UUID.randomUUID();
        setupSecurityContext(staffBId, "receptionist-b@homestay.com");

        // Staff B replays with identical key and payload
        AdvanceReceiptResponse replayResp = advanceReceiptService.recordAdvanceReceipt(testFolio.getId(), key, req);
        assertThat(replayResp.getId()).isEqualTo(firstResp.getId());
        assertThat(replayResp.getReceiptNumber()).isEqualTo(firstResp.getReceiptNumber());
        assertThat(replayResp.getJournalEntryId()).isEqualTo(firstResp.getJournalEntryId());

        // Verify counts in DB remain exactly 1
        Integer receiptCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM guest_advance_receipts WHERE idempotency_key = ?",
                Integer.class, key
        );
        assertThat(receiptCount).isEqualTo(1);

        Integer jeCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM finance_journal_entries WHERE idempotency_key = ?",
                Integer.class, key
        );
        assertThat(jeCount).isEqualTo(1);
    }

    @Test
    @DisplayName("25. Payment verification mode recorded accurately and immutable")
    void test25_PaymentVerificationModeIntegrity() {
        // Cash payment sets PHYSICAL_CASH_ACKNOWLEDGED
        AdvanceReceiptCreateRequest cashReq = new AdvanceReceiptCreateRequest();
        cashReq.setPaymentMethod(PaymentMethod.CASH);
        cashReq.setAmount(new BigDecimal("2000.00"));

        AdvanceReceiptResponse cashResp = advanceReceiptService.recordAdvanceReceipt(
                testFolio.getId(), UUID.randomUUID().toString(), cashReq
        );
        assertThat(cashResp.getVerificationMode()).isEqualTo(PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED);

        // Electronic UPI payment sets MANUAL_STAFF_ATTESTATION
        AdvanceReceiptCreateRequest upiReq = new AdvanceReceiptCreateRequest();
        upiReq.setPaymentMethod(PaymentMethod.UPI);
        upiReq.setAmount(new BigDecimal("3000.00"));
        upiReq.setExternalReference("UTR-UPI-8899");
        upiReq.setVerified(true);
        upiReq.setVerificationNotes("Verified with HDFC mobile banking app alert");

        AdvanceReceiptResponse upiResp = advanceReceiptService.recordAdvanceReceipt(
                testFolio.getId(), UUID.randomUUID().toString(), upiReq
        );
        assertThat(upiResp.getVerificationMode()).isEqualTo(PaymentVerificationMode.MANUAL_STAFF_ATTESTATION);

        // Direct SQL update to alter verification_mode is rejected by trigger
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        assertThatThrownBy(() -> adminJdbc.update(
                "UPDATE guest_advance_receipts SET verification_mode = 'AUTOMATED_BANK_RECONCILIATION' WHERE id = ?",
                cashResp.getId()
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("Posted advance receipt fields are immutable");
    }

    @Test
    @DisplayName("26. Database immutability trigger rejects receipt linking to unposted or mismatched journal entry")
    void test26_TriggerRejectsUnpostedOrMismatchedJournalEntry() {
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        UUID debitAccount = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, testPropertyA.getId()
        );
        UUID creditAccount = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '2100'", UUID.class, testPropertyA.getId()
        );
        UUID periodId = appJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' LIMIT 1", UUID.class, testPropertyA.getId()
        );

        // Create a DRAFT journal entry (not POSTED)
        UUID draftJournalId = UUID.randomUUID();
        UUID fakeReceiptId = UUID.randomUUID();
        adminJdbc.update(
                "INSERT INTO finance_journal_entries (" +
                        "id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, " +
                        "entry_type, status, currency, description, source_type, source_id, total_amount, created_by" +
                        ") VALUES (?, ?, ?, 'JE-TEST-DRAFT', CURRENT_DATE, CURRENT_DATE, 'STANDARD', 'DRAFT', 'INR', 'Draft JE', 'ADVANCE_RECEIPT', ?, 0.00, 'TEST')",
                draftJournalId, testPropertyA.getId(), periodId, fakeReceiptId
        );

        // Attempt to insert receipt referencing DRAFT journal entry must fail trigger
        assertThatThrownBy(() -> adminJdbc.update(
                "INSERT INTO guest_advance_receipts (" +
                        "id, property_id, folio_id, reservation_id, guest_id, receipt_number, payment_method, " +
                        "verification_mode, amount, currency, status, debit_account_id, credit_account_id, journal_entry_id, " +
                        "idempotency_key, request_fingerprint, created_by, updated_by" +
                        ") VALUES (?, ?, ?, ?, ?, 'REC-FAKE-DRAFT', 'CASH', 'PHYSICAL_CASH_ACKNOWLEDGED', 1500.00, 'INR', 'POSTED', ?, ?, ?, 'KEY-DRAFT', 'FP-DRAFT', 'TEST', 'TEST')",
                fakeReceiptId, testPropertyA.getId(), testFolio.getId(), testFolio.getReservationId(), testFolio.getGuestId(),
                debitAccount, creditAccount, draftJournalId
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("Financial integrity violation");

        // Now post a valid journal entry with amount 2500.00 via service
        AdvanceReceiptCreateRequest validReq = new AdvanceReceiptCreateRequest();
        validReq.setPaymentMethod(PaymentMethod.CASH);
        validReq.setAmount(new BigDecimal("2500.00"));
        AdvanceReceiptResponse validResp = advanceReceiptService.recordAdvanceReceipt(
                testFolio.getId(), UUID.randomUUID().toString(), validReq
        );
        UUID postedJournalId = validResp.getJournalEntryId();
        UUID fakeReceipt2Id = UUID.randomUUID();

        // Attempt to insert receipt with mismatched amount (e.g. 5000.00 != 2500.00) must fail trigger
        assertThatThrownBy(() -> adminJdbc.update(
                "INSERT INTO guest_advance_receipts (" +
                        "id, property_id, folio_id, reservation_id, guest_id, receipt_number, payment_method, " +
                        "verification_mode, amount, currency, status, debit_account_id, credit_account_id, journal_entry_id, " +
                        "idempotency_key, request_fingerprint, created_by, updated_by" +
                        ") VALUES (?, ?, ?, ?, ?, 'REC-FAKE-MISMATCH', 'CASH', 'PHYSICAL_CASH_ACKNOWLEDGED', 5000.00, 'INR', 'POSTED', ?, ?, ?, 'KEY-MISMATCH', 'FP-MISMATCH', 'TEST', 'TEST')",
                fakeReceipt2Id, testPropertyA.getId(), testFolio.getId(), testFolio.getReservationId(), testFolio.getGuestId(),
                debitAccount, creditAccount, postedJournalId
        )).isInstanceOf(DataAccessException.class)
          .hasMessageContaining("Financial integrity violation");
    }

    @Test
    @DisplayName("V45-V48: authenticated-role source reservation, independent review and verified refund journal")
    void testV49_SourceLinkedVerifiedAdvanceRefundIsBalancedAndIdempotent() throws InterruptedException {
        AdvanceReceiptCreateRequest receiptRequest = new AdvanceReceiptCreateRequest();
        receiptRequest.setPaymentMethod(PaymentMethod.CASH);
        receiptRequest.setAmount(new BigDecimal("5000.00"));
        AdvanceReceiptResponse postedReceipt = advanceReceiptService.recordAdvanceReceipt(
                testFolio.getId(), UUID.randomUUID().toString(), receiptRequest);

        JdbcTemplate admin = createAdminJdbcTemplate();
        UUID requester = UUID.randomUUID();
        UUID reviewer = UUID.randomUUID();
        UUID verifier = UUID.randomUUID();
        String hash = "$2a$12$" + "A".repeat(53);
        String suffix = UUID.randomUUID().toString().replace("-", "");
        try {
            admin.update("INSERT INTO staff_users(id,email,password_hash,first_name) VALUES(?,?,?,'QA')",
                    requester, "refund-req-" + suffix + "@example.test", hash);
            admin.update("INSERT INTO staff_users(id,email,password_hash,first_name) VALUES(?,?,?,'QA')",
                    reviewer, "refund-review-" + suffix + "@example.test", hash);
            admin.update("INSERT INTO staff_users(id,email,password_hash,first_name) VALUES(?,?,?,'QA')",
                    verifier, "refund-verifier-" + suffix + "@example.test", hash);
            admin.update("INSERT INTO staff_property_roles(staff_user_id,property_id,role_code) VALUES(?,?,'RECEPTIONIST')",
                    requester,testPropertyA.getId());
            admin.update("INSERT INTO staff_property_roles(staff_user_id,property_id,role_code) VALUES(?,?,'PROPERTY_ADMIN')",
                    reviewer,testPropertyA.getId());
            admin.update("INSERT INTO staff_property_roles(staff_user_id,property_id,role_code) VALUES(?,?,'PROPERTY_ADMIN')",
                    verifier,testPropertyA.getId());
            UUID bankId = UUID.randomUUID();
            admin.update("""
                    INSERT INTO finance_bank_accounts (
                      id,property_id,gl_account_id,account_label,bank_name,
                      account_type,currency,created_by)
                    SELECT ?,a.property_id,a.id,?,'Synthetic Bank',
                      'CURRENT','INR','test-refund'
                    FROM finance_accounts a
                    WHERE a.property_id=? AND a.account_code='1020'
                    """, bankId, "Refund Test Bank " + suffix, testPropertyA.getId());


            String key = UUID.randomUUID().toString();
            UUID refundId = appJdbcTemplate.queryForObject(
                    "SELECT fn_v45_submit_advance_refund_request(?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), testFolio.getId(), postedReceipt.getId(),
                    new BigDecimal("2000.00"), "Cancelled before check-in", "Receipt evidence signed",
                    key, requester);
            UUID replay = appJdbcTemplate.queryForObject(
                    "SELECT fn_v45_submit_advance_refund_request(?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), testFolio.getId(), postedReceipt.getId(),
                    new BigDecimal("2000.00"), "Cancelled before check-in", "Receipt evidence signed",
                    key, requester);
            assertThat(replay).isEqualTo(refundId);

            assertThatThrownBy(() -> appJdbcTemplate.queryForObject(
                    "SELECT fn_v45_submit_advance_refund_request(?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), testFolio.getId(), postedReceipt.getId(),
                    new BigDecimal("3500.00"), "Over-reserving liability", "Receipt evidence signed",
                    UUID.randomUUID().toString(), requester)).isInstanceOf(DataAccessException.class);

            assertThatThrownBy(() -> appJdbcTemplate.queryForObject(
                    "SELECT fn_v46_review_advance_refund_request(?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), refundId, "APPROVED", "Self review", "Self evidence",
                    requester)).isInstanceOf(DataAccessException.class);

            UUID reviewId = appJdbcTemplate.queryForObject(
                    "SELECT fn_v46_review_advance_refund_request(?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), refundId, "APPROVED", "Original receipt checked",
                    "Independent approval evidence", reviewer);
            assertThat(reviewId).isNotNull();
            assertThatThrownBy(() -> appJdbcTemplate.queryForObject(
                    "SELECT fn_v49_record_verified_advance_refund(?,?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), refundId, bankId, "BANK_PAYMENT", "UTR-" + suffix,
                    "Bank debit separately confirmed", false, true, reviewer))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> appJdbcTemplate.queryForObject(
                    "SELECT fn_v49_record_verified_advance_refund(?,?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), refundId, bankId, "BANK_PAYMENT", "UTR-" + suffix,
                    "Bank debit separately confirmed", false, false, verifier))
                    .isInstanceOf(DataAccessException.class);

            String bankRef = "UTR-" + suffix;
            UUID payoutId = appJdbcTemplate.queryForObject(
                    "SELECT fn_v49_record_verified_advance_refund(?,?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), refundId, bankId, "BANK_PAYMENT", bankRef,
                    "Bank debit separately confirmed", false, true, verifier);
            assertThat(payoutId).isNotNull();
            assertThat(appJdbcTemplate.queryForObject(
                    "SELECT status FROM guest_advance_refund_disbursements WHERE id=?", String.class, payoutId))
                    .isEqualTo("POSTED");
            // The business dashboard MUST reconcile liabilities after actual
            // settlement; before this fix, its subledger overstated advances
            // because it omitted the posted Dr 2100 refund.
            var afterBankRefund = financeReportingService.getDashboard(
                    testPropertyA.getId(), null, null, null, null);
            assertThat(afterBankRefund.getAsOfBalances().getUnappliedGuestAdvances())
                    .isEqualByComparingTo("3000.00");
            assertThat(afterBankRefund.getReconciliation().isUnappliedAdvancesSubledgerReconciled())
                    .isTrue();
            assertThat(afterBankRefund.getReconciliation().getUnappliedAdvancesSubledgerDifference())
                    .isEqualByComparingTo("0.00");
            UUID journal = appJdbcTemplate.queryForObject(
                    "SELECT journal_entry_id FROM guest_advance_refund_disbursements WHERE id=?", UUID.class, payoutId);
            assertThat(appJdbcTemplate.queryForObject(
                    "SELECT status FROM finance_journal_entries WHERE id=?", String.class, journal))
                    .isEqualTo("POSTED");
            List<Map<String, Object>> lines = appJdbcTemplate.queryForList(
                    "SELECT a.account_code,l.debit_amount,l.credit_amount FROM finance_journal_lines l " +
                            "JOIN finance_accounts a ON a.property_id=l.property_id AND a.id=l.account_id " +
                            "WHERE l.journal_entry_id=? ORDER BY l.line_number",journal);
            assertThat(lines).hasSize(2);
            assertThat(lines.get(0).get("account_code")).isEqualTo("2100");
            assertThat(new BigDecimal(lines.get(0).get("debit_amount").toString()))
                    .isEqualByComparingTo("2000.00");
            assertThat(lines.get(1).get("account_code")).isEqualTo("1020");
            assertThat(new BigDecimal(lines.get(1).get("credit_amount").toString()))
                    .isEqualByComparingTo("2000.00");

            UUID secondPost = appJdbcTemplate.queryForObject(
                    "SELECT fn_v49_record_verified_advance_refund(?,?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), refundId, bankId, "BANK_PAYMENT", bankRef,
                    "Bank debit separately confirmed", false, true, verifier);
            assertThat(secondPost).isEqualTo(payoutId);

            // Four independent database calls race for the exact same
            // already-verified payout; every caller must receive the one
            // immutable settlement record rather than a second journal.
            ExecutorService payoutRace = Executors.newFixedThreadPool(4);
            CountDownLatch readyPayout = new CountDownLatch(4);
            CountDownLatch startPayout = new CountDownLatch(1);
            List<UUID> payoutResults = Collections.synchronizedList(new ArrayList<>());
            List<Throwable> payoutErrors = Collections.synchronizedList(new ArrayList<>());
            try {
                for (int i = 0; i < 4; i++) {
                    payoutRace.submit(() -> {
                        readyPayout.countDown();
                        try {
                            if (!startPayout.await(5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("Concurrent refund test could not start");
                            }
                            payoutResults.add(appJdbcTemplate.queryForObject(
                                    "SELECT fn_v49_record_verified_advance_refund(?,?,?,?,?,?,?,?,?)",
                                    UUID.class, testPropertyA.getId(), refundId, bankId, "BANK_PAYMENT", bankRef,
                                    "Bank debit separately confirmed", false, true, verifier));
                        } catch (Throwable ex) {
                            payoutErrors.add(ex);
                        }
                    });
                }
                assertThat(readyPayout.await(10, TimeUnit.SECONDS)).isTrue();
                startPayout.countDown();
                payoutRace.shutdown();
                assertThat(payoutRace.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
                assertThat(payoutErrors).as("Concurrent settlement replays should be idempotent")
                        .isEmpty();
                assertThat(payoutResults).hasSize(4).allMatch(payoutId::equals);
                assertThat(appJdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM finance_journal_entries WHERE source_type = 'GUEST_ADVANCE_REFUND' " +
                                "AND source_id = ?", Integer.class, payoutId)).isEqualTo(1);
            } finally {
                startPayout.countDown();
                payoutRace.shutdownNow();
            }

            assertThat(appJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM guest_advance_refund_disbursements WHERE request_id=?",
                    Integer.class,refundId)).isEqualTo(1);
            // Rejected requests release their own hold, without affecting prior
            // bank settlements. Cash settlements must use the same journal rules.
            UUID rejectedRequest = appJdbcTemplate.queryForObject(
                    "SELECT fn_v45_submit_advance_refund_request(?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), testFolio.getId(), postedReceipt.getId(),
                    new BigDecimal("2500.00"), "Cancellation pending policy review",
                    "Independent cash review document", UUID.randomUUID().toString(), requester);
            UUID rejectionId = appJdbcTemplate.queryForObject(
                    "SELECT fn_v46_review_advance_refund_request(?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), rejectedRequest, "REJECTED", "Insufficient cancellation evidence",
                    "Review attachment B", reviewer);
            assertThat(rejectionId).isNotNull();
            UUID cashRequest = appJdbcTemplate.queryForObject(
                    "SELECT fn_v45_submit_advance_refund_request(?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), testFolio.getId(), postedReceipt.getId(),
                    new BigDecimal("2500.00"), "Cancellation documentation supplied",
                    "Signed cash refund evidence", UUID.randomUUID().toString(), requester);
            assertThat(cashRequest).isNotNull();
            assertThat(appJdbcTemplate.queryForObject(
                    "SELECT fn_v46_review_advance_refund_request(?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), cashRequest, "APPROVED", "Independently checked",
                    "Independent cash approval", reviewer)).isNotNull();
            assertThatThrownBy(() -> appJdbcTemplate.queryForObject(
                    "SELECT fn_v49_record_verified_advance_refund(?,?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), cashRequest, null, "CASH_PAYMENT", null,
                    "Cash returned with witness confirmation", false, false, verifier))
                    .isInstanceOf(DataAccessException.class);
            UUID cashPayout = appJdbcTemplate.queryForObject(
                    "SELECT fn_v49_record_verified_advance_refund(?,?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), cashRequest, null, "CASH_PAYMENT", null,
                    "Cash returned with witness confirmation", true, false, verifier);
            assertThat(cashPayout).isNotNull();
            UUID cashJournal = appJdbcTemplate.queryForObject(
                    "SELECT journal_entry_id FROM guest_advance_refund_disbursements WHERE id=?",
                    UUID.class,cashPayout);
            List<Map<String,Object>> cashLines = appJdbcTemplate.queryForList(
                    "SELECT a.account_code,l.debit_amount,l.credit_amount FROM finance_journal_lines l " +
                            "JOIN finance_accounts a ON a.property_id=l.property_id AND a.id=l.account_id " +
                            "WHERE l.journal_entry_id=? ORDER BY l.line_number", cashJournal);
            assertThat(cashLines).hasSize(2);
            assertThat(cashLines.get(0).get("account_code")).isEqualTo("2100");
            assertThat(cashLines.get(1).get("account_code")).isEqualTo("1010");
            assertThat(new BigDecimal(cashLines.get(1).get("credit_amount").toString()))
                    .isEqualByComparingTo("2500.00");
            var afterCashRefund = financeReportingService.getDashboard(
                    testPropertyA.getId(), null, null, null, null);
            assertThat(afterCashRefund.getAsOfBalances().getUnappliedGuestAdvances())
                    .isEqualByComparingTo("500.00");
            assertThat(afterCashRefund.getReconciliation().isUnappliedAdvancesSubledgerReconciled())
                    .isTrue();
            assertThat(afterCashRefund.getReconciliation().getUnappliedAdvancesSubledgerDifference())
                    .isEqualByComparingTo("0.00");
            assertThatThrownBy(() -> appJdbcTemplate.queryForObject(
                    "SELECT fn_v45_submit_advance_refund_request(?,?,?,?,?,?,?,?)", UUID.class,
                    testPropertyA.getId(), testFolio.getId(), postedReceipt.getId(),
                    new BigDecimal("600.00"), "Would overdraw remaining advance",
                    "Reconciliation discrepancy", UUID.randomUUID().toString(), requester))
                    .isInstanceOf(DataAccessException.class);

            // The receipt has ₹500 remaining after ₹2,000 bank and ₹2,500
            // cash refunds. Two competing ₹400 reservations must serialize
            // on the folio and never reserve ₹800 of the last ₹500.
            ExecutorService reservationRace = Executors.newFixedThreadPool(2);
            CountDownLatch reservationReady = new CountDownLatch(2);
            CountDownLatch reservationGo = new CountDownLatch(1);
            List<UUID> createdReservations = Collections.synchronizedList(new ArrayList<>());
            List<Throwable> rejectedReservations = Collections.synchronizedList(new ArrayList<>());
            try {
                for (int i = 0; i < 2; i++) {
                    reservationRace.submit(() -> {
                        reservationReady.countDown();
                        try {
                            if (!reservationGo.await(5, TimeUnit.SECONDS)) {
                                throw new IllegalStateException("Concurrent reservation did not start");
                            }
                            UUID created = appJdbcTemplate.queryForObject(
                                    "SELECT fn_v45_submit_advance_refund_request(?,?,?,?,?,?,?,?)",
                                    UUID.class, testPropertyA.getId(), testFolio.getId(),
                                    postedReceipt.getId(), new BigDecimal("400.00"),
                                    "Guest requests remaining unused funds",
                                    "Validated original advance receipt",
                                    UUID.randomUUID().toString(), requester);
                            createdReservations.add(created);
                        } catch (DataAccessException expectedOverReservation) {
                            rejectedReservations.add(expectedOverReservation);
                        } catch (Throwable unexpected) {
                            rejectedReservations.add(unexpected);
                        }
                    });
                }
                assertThat(reservationReady.await(10, TimeUnit.SECONDS)).isTrue();
                reservationGo.countDown();
                reservationRace.shutdown();
                assertThat(reservationRace.awaitTermination(30, TimeUnit.SECONDS)).isTrue();
                assertThat(createdReservations).as("One ₹400 reservation can succeed").hasSize(1);
                assertThat(rejectedReservations).as("The competing ₹400 reservation must be denied")
                        .hasSize(1).allMatch(DataAccessException.class::isInstance);
                assertThat(appJdbcTemplate.queryForObject(
                        "SELECT COALESCE(SUM(r.amount),0) FROM guest_refund_requests r " +
                                "LEFT JOIN guest_refund_review_decisions d " +
                                "ON d.property_id=r.property_id AND d.request_id=r.id " +
                                "WHERE r.property_id=? AND r.original_advance_receipt_id=? " +
                                "AND d.decision IS DISTINCT FROM 'REJECTED'",
                        BigDecimal.class, testPropertyA.getId(), postedReceipt.getId()))
                        .isEqualByComparingTo("4900.00");
                UUID racingRequestId = createdReservations.get(0);
                UUID independentReview = appJdbcTemplate.queryForObject(
                        "SELECT fn_v46_review_advance_refund_request(?,?,?,?,?,?)", UUID.class,
                        testPropertyA.getId(), racingRequestId, "APPROVED",
                        "Remaining receipt balance independently checked",
                        "Concurrent payout test review", reviewer);
                assertThat(independentReview).isNotNull();

                // This time race the FIRST accounting post (not just a replay
                // after posting). The parent folio lock and unique payout FK
                // must result in one disbursement AND one posted journal.
                ExecutorService initialPayoutRace = Executors.newFixedThreadPool(4);
                CountDownLatch initialReady = new CountDownLatch(4);
                CountDownLatch initialGo = new CountDownLatch(1);
                List<UUID> initialPayoutResults = Collections.synchronizedList(new ArrayList<>());
                List<Throwable> initialPayoutErrors = Collections.synchronizedList(new ArrayList<>());
                try {
                    for (int i = 0; i < 4; i++) {
                        initialPayoutRace.submit(() -> {
                            initialReady.countDown();
                            try {
                                if (!initialGo.await(5, TimeUnit.SECONDS)) {
                                    throw new IllegalStateException("Initial payout race was not released");
                                }
                                initialPayoutResults.add(appJdbcTemplate.queryForObject(
                                        "SELECT fn_v49_record_verified_advance_refund(?,?,?,?,?,?,?,?,?)",
                                        UUID.class, testPropertyA.getId(), racingRequestId, null,
                                        "CASH_PAYMENT", null, "Independent cash handover evidenced",
                                        true, false, verifier));
                            } catch (Throwable error) {
                                initialPayoutErrors.add(error);
                            }
                        });
                    }
                    assertThat(initialReady.await(10, TimeUnit.SECONDS)).isTrue();
                    initialGo.countDown();
                    initialPayoutRace.shutdown();
                    assertThat(initialPayoutRace.awaitTermination(40, TimeUnit.SECONDS)).isTrue();
                    assertThat(initialPayoutErrors).as("Racing first payout must be idempotent")
                            .isEmpty();
                    assertThat(initialPayoutResults).hasSize(4)
                            .allMatch(initialPayoutResults.get(0)::equals);
                    assertThat(appJdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM guest_advance_refund_disbursements " +
                                    "WHERE property_id=? AND request_id=?",
                            Integer.class, testPropertyA.getId(), racingRequestId)).isEqualTo(1);
                    assertThat(appJdbcTemplate.queryForObject(
                            "SELECT COUNT(*) FROM finance_journal_entries " +
                                    "WHERE property_id=? AND source_type='GUEST_ADVANCE_REFUND' " +
                                    "AND source_id=?",
                            Integer.class, testPropertyA.getId(), initialPayoutResults.get(0)))
                            .isEqualTo(1);
                } finally {
                    initialGo.countDown();
                    initialPayoutRace.shutdownNow();
                }

            } finally {
                reservationGo.countDown();
                reservationRace.shutdownNow();
            }


            assertThatThrownBy(() -> admin.update(
                    "UPDATE guest_advance_refund_disbursements SET amount=2500.00 WHERE id=?",payoutId))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            // Disposable test database only. Drop source-linked refund fixtures
            // before test staff because the payout FK intentionally uses RESTRICT.
            admin.execute("TRUNCATE TABLE guest_advance_refund_disbursements, " +
                    "guest_refund_review_decisions, guest_refund_requests CASCADE");
            admin.update("DELETE FROM staff_users WHERE id IN (?,?,?)", requester, reviewer, verifier);
        }
    }
}
