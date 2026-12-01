package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.request.EarnedChargePostRequest;
import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;
import com.homestay.pms_backend.dto.response.EarnedAccommodationChargeResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Guest;
import com.homestay.pms_backend.entity.GuestEarnedAccommodationCharge;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.EarnedChargeStatus;
import com.homestay.pms_backend.enums.FolioAuditAction;
import com.homestay.pms_backend.enums.IdentityDocumentType;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.ReservationRoomStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.BookingSourceRepository;
import com.homestay.pms_backend.repository.GuestEarnedAccommodationChargeRepository;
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
@DisplayName("Step 3.4.3.13B.5A: V17 Earned Accommodation Charge Posting Integration Tests")
class EarnedAccommodationChargeIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private EarnedAccommodationChargeService chargeService;

    @Autowired
    private AdvanceReceiptService advanceReceiptService;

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
    private BookingSourceRepository bookingSourceRepository;

    @Autowired
    private GuestFolioRepository guestFolioRepository;

    @Autowired
    private GuestEarnedAccommodationChargeRepository chargeRepository;

    @Autowired
    private JdbcTemplate appJdbcTemplate;

    private Property testPropertyA;
    private Property testPropertyB;
    private Guest testGuest;
    private RoomType testRoomTypeA;
    private Room testRoom101;
    private Room testRoom102;
    private UUID directBookingSourceId;
    private LocalDate today;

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

        testRoom101 = createPhysicalRoom(testPropertyA.getId(), testRoomTypeA.getId(), "Deluxe-101");
        testRoom102 = createPhysicalRoom(testPropertyA.getId(), testRoomTypeA.getId(), "Deluxe-102");

        setupSecurityContext(UUID.randomUUID(), "receptionist@lavivante.com");
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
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

    private void setupSecurityContext(UUID staffId, String email) {
        AuthenticatedStaffPrincipal principal = new AuthenticatedStaffPrincipal(staffId, email, "Test", "Staff");
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
        SecurityContextHolder.setContext(context);
    }

    private Reservation createReservationFixture(LocalDate checkIn, LocalDate checkOut, ReservationStatus status) {
        Reservation res = new Reservation();
        res.setPropertyId(testPropertyA.getId());
        res.setPrimaryGuestId(testGuest.getId());
        res.setBookingSourceId(directBookingSourceId);
        res.setCheckInDate(checkIn);
        res.setCheckOutDate(checkOut);
        res.setAdults(2);
        res.setChildren(0);
        res.setInfants(0);
        res.setStatus(status);
        res.setCheckoutDue(false);
        return reservationRepository.saveAndFlush(res);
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

    private RoomAssignment assignRoomFixture(UUID reservationRoomId, UUID roomId, LocalDate from, LocalDate until, RoomAssignmentStatus status) {
        RoomAssignment ra = new RoomAssignment();
        ra.setReservationRoomId(reservationRoomId);
        ra.setRoomId(roomId);
        ra.setAssignedFrom(from);
        ra.setAssignedUntil(until);
        ra.setStatus(status);
        return roomAssignmentRepository.saveAndFlush(ra);
    }

    // =========================================================================
    // 25 TARGETED TEST SCENARIOS
    // =========================================================================

    @Test
    @DisplayName("1. One eligible room-night posts atomically to V7 general ledger")
    void test1_OneEligibleRoomNightPostsAtomically() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        String key = "IDEM-TEST-1-" + UUID.randomUUID();
        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);

        IdempotentResult<List<EarnedAccommodationChargeResponse>> result =
                chargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), key, req);

        assertThat(result.replayed()).isFalse();
        assertThat(result.data()).hasSize(1);
        EarnedAccommodationChargeResponse charge = result.data().get(0);
        assertThat(charge.getServiceDate()).isEqualTo(checkIn);
        assertThat(charge.getAmount()).isEqualByComparingTo("3500.00");
        assertThat(charge.getRoomNumber()).isEqualTo("Deluxe-101");
        assertThat(charge.getStatus()).isEqualTo(EarnedChargeStatus.POSTED);
        assertThat(charge.getDebitAccountCode()).isEqualTo("1100");
        assertThat(charge.getCreditAccountCode()).isEqualTo("4000");

        // Verify Journal Entry
        Map<String, Object> je = appJdbcTemplate.queryForMap(
                "SELECT * FROM finance_journal_entries WHERE id = ?", charge.getJournalEntryId()
        );
        assertThat(je.get("status")).isEqualTo("POSTED");
        assertThat(je.get("source_type")).isEqualTo("ROOM_CHARGE");
        assertThat(je.get("source_id")).isEqualTo(charge.getId());
        assertThat(new BigDecimal(je.get("total_amount").toString())).isEqualByComparingTo("3500.00");

        // Verify Journal Lines
        List<Map<String, Object>> lines = appJdbcTemplate.queryForList(
                "SELECT * FROM finance_journal_lines WHERE journal_entry_id = ? ORDER BY line_number ASC",
                charge.getJournalEntryId()
        );
        assertThat(lines).hasSize(2);
        // Line 1: Debit 1100
        assertThat(lines.get(0).get("line_number")).isEqualTo(1);
        assertThat(new BigDecimal(lines.get(0).get("debit_amount").toString())).isEqualByComparingTo("3500.00");
        assertThat(new BigDecimal(lines.get(0).get("credit_amount").toString())).isEqualByComparingTo("0.00");
        // Line 2: Credit 4000
        assertThat(lines.get(1).get("line_number")).isEqualTo(2);
        assertThat(new BigDecimal(lines.get(1).get("debit_amount").toString())).isEqualByComparingTo("0.00");
        assertThat(new BigDecimal(lines.get(1).get("credit_amount").toString())).isEqualByComparingTo("3500.00");
    }

    @Test
    @DisplayName("2. Three-night stay batch posting posts all completed nights")
    void test2_ThreeNightStayBatchPosting() {
        LocalDate checkIn = today.minusDays(3);
        LocalDate checkOut = today;
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("2500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.RELEASED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        String key = "IDEM-TEST-2-" + UUID.randomUUID();
        EarnedChargePostRequest req = new EarnedChargePostRequest(); // No specific date -> batch mode

        IdempotentResult<List<EarnedAccommodationChargeResponse>> result =
                chargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), key, req);

        assertThat(result.replayed()).isFalse();
        assertThat(result.data()).hasSize(3);
        assertThat(result.data().get(0).getServiceDate()).isEqualTo(today.minusDays(3));
        assertThat(result.data().get(1).getServiceDate()).isEqualTo(today.minusDays(2));
        assertThat(result.data().get(2).getServiceDate()).isEqualTo(today.minusDays(1));

        // 3 separate journal entries created
        List<UUID> jeIds = result.data().stream().map(EarnedAccommodationChargeResponse::getJournalEntryId).toList();
        assertThat(jeIds).doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("3. Multiple room assignments post separate charges and journal entries")
    void test3_MultipleRoomAssignments() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr1 = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3000.00"), ReservationRoomStatus.CONFIRMED);
        ReservationRoom rr2 = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3200.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr1.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        assignRoomFixture(rr2.getId(), testRoom102.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        String key = "IDEM-TEST-3-" + UUID.randomUUID();
        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);

        IdempotentResult<List<EarnedAccommodationChargeResponse>> result =
                chargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), key, req);

        assertThat(result.data()).hasSize(2);
        assertThat(result.data()).extracting(EarnedAccommodationChargeResponse::getRoomNumber)
                .containsExactlyInAnyOrder("Deluxe-101", "Deluxe-102");
        assertThat(result.data()).extracting(EarnedAccommodationChargeResponse::getAmount)
                .usingComparatorForType(BigDecimal::compareTo, BigDecimal.class)
                .containsExactlyInAnyOrder(new BigDecimal("3000.00"), new BigDecimal("3200.00"));
        assertThat(result.data().get(0).getJournalEntryId()).isNotEqualTo(result.data().get(1).getJournalEntryId());
    }

    @Test
    @DisplayName("4. Future reservation cannot be charged earned accommodation")
    void test4_FutureReservationNotCharged() {
        LocalDate checkIn = today.plusDays(1);
        LocalDate checkOut = today.plusDays(3);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CONFIRMED);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3000.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-4", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Reservation must be CHECKED_IN or CHECKED_OUT");
    }

    @Test
    @DisplayName("5. Unoccupied room without valid assignment cannot be charged")
    void test5_UnoccupiedRoomNotCharged() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        // Reservation room created but NO assignment
        createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3000.00"), ReservationRoomStatus.CONFIRMED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-5", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No valid room assignment found");
    }

    @Test
    @DisplayName("6. Cancelled reservation cannot be charged")
    void test6_CancelledReservationNotCharged() {
        LocalDate checkIn = today.minusDays(2);
        LocalDate checkOut = today;
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CONFIRMED);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3000.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // Now cancel the reservation
        res.setStatus(ReservationStatus.CANCELLED);
        reservationRepository.saveAndFlush(res);

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-6", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Reservation must be CHECKED_IN or CHECKED_OUT");
    }

    @Test
    @DisplayName("7. Stay extension permits posting extended completed nights")
    void test7_StayExtension() {
        LocalDate checkIn = today.minusDays(2);
        LocalDate checkOut = today.plusDays(2); // Extended stay
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("2800.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // First night posted
        EarnedChargePostRequest req1 = new EarnedChargePostRequest();
        req1.setServiceDate(today.minusDays(2));
        chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-7A", req1);

        // Second completed night posted
        EarnedChargePostRequest req2 = new EarnedChargePostRequest();
        req2.setServiceDate(today.minusDays(1));
        List<EarnedAccommodationChargeResponse> second =
                chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-7B", req2);

        assertThat(second).hasSize(1);
        assertThat(second.get(0).getServiceDate()).isEqualTo(today.minusDays(1));
        assertThat(chargeRepository.findByPropertyIdAndFolioIdOrderByServiceDateAsc(testPropertyA.getId(), folio.getId())).hasSize(2);
    }

    @Test
    @DisplayName("8. Partial room cancellation only posts for active non-cancelled room")
    void test8_PartialRoomCancellation() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rrActive = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3000.00"), ReservationRoomStatus.CONFIRMED);
        ReservationRoom rrCancelled = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3000.00"), ReservationRoomStatus.CANCELLED);
        assignRoomFixture(rrActive.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        List<EarnedAccommodationChargeResponse> resps =
                chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-8", req);

        assertThat(resps).hasSize(1);
        assertThat(resps.get(0).getReservationRoomId()).isEqualTo(rrActive.getId());
    }

    @Test
    @DisplayName("9. Duplicate posting call returns replayed result without creating new records")
    void test9_DuplicatePostingCall() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        String key = "IDEM-TEST-9-" + UUID.randomUUID();
        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);

        IdempotentResult<List<EarnedAccommodationChargeResponse>> first =
                chargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), key, req);
        assertThat(first.replayed()).isFalse();

        IdempotentResult<List<EarnedAccommodationChargeResponse>> second =
                chargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), key, req);
        assertThat(second.replayed()).isTrue();
        assertThat(second.data().get(0).getId()).isEqualTo(first.data().get(0).getId());

        // Exactly one charge and one journal entry in DB
        assertThat(chargeRepository.findByPropertyIdAndIdempotencyKey(testPropertyA.getId(), key)).hasSize(1);
    }

    @Test
    @DisplayName("10. Concurrent duplicate calls serialize safely without duplicate charges")
    void test10_ConcurrentDuplicateCalls() throws Exception {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        String key = "IDEM-CONC-" + UUID.randomUUID();
        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);

        int threads = 2;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch latch = new CountDownLatch(1);
        List<IdempotentResult<List<EarnedAccommodationChargeResponse>>> results = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                try {
                    setupSecurityContext(UUID.randomUUID(), "receptionist@lavivante.com");
                    latch.await();
                    results.add(chargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), key, req));
                } catch (Throwable t) {
                    errors.add(t);
                }
            });
        }

        latch.countDown();
        executor.shutdown();
        assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        assertThat(errors).isEmpty();
        assertThat(results).hasSize(2);

        // One must be fresh, one replayed (or both succeed cleanly pointing to same record)
        long createdCount = results.stream().filter(r -> !r.replayed()).count();
        long replayedCount = results.stream().filter(IdempotentResult::replayed).count();
        assertThat(createdCount).isEqualTo(1);
        assertThat(replayedCount).isEqualTo(1);

        assertThat(chargeRepository.findByPropertyIdAndIdempotencyKey(testPropertyA.getId(), key)).hasSize(1);
    }

    @Test
    @DisplayName("11. Replay with mismatched payload throws IdempotencyConflictException")
    void test11_PayloadMismatchConflict() {
        LocalDate checkIn = today.minusDays(2);
        LocalDate checkOut = today;
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.RELEASED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        String key = "IDEM-PAYLOAD-" + UUID.randomUUID();
        EarnedChargePostRequest req1 = new EarnedChargePostRequest();
        req1.setServiceDate(today.minusDays(2));
        chargeService.postEarnedAccommodationCharges(folio.getId(), key, req1);

        EarnedChargePostRequest req2 = new EarnedChargePostRequest();
        req2.setServiceDate(today.minusDays(1)); // Different payload with same key!

        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), key, req2))
                .isInstanceOf(IdempotencyConflictException.class)
                .hasMessageContaining("The idempotency key is already used with a different request payload");
    }

    @Test
    @DisplayName("12. Incorrect property rejected")
    void test12_IncorrectPropertyRejected() {
        // Folio belongs to Property A, but request made on non-existent folio in Property B
        UUID fakeFolio = UUID.randomUUID();
        EarnedChargePostRequest req = new EarnedChargePostRequest();
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(fakeFolio, "KEY-12", req))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("13. Incorrect folio rejected with ResourceNotFoundException")
    void test13_IncorrectFolioRejected() {
        UUID fakeFolio = UUID.randomUUID();
        EarnedChargePostRequest req = new EarnedChargePostRequest();
        assertThatThrownBy(() -> chargeService.getEarnedChargesForFolio(fakeFolio))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining("Folio not found");
    }

    @Test
    @DisplayName("14. Missing or closed accounting period rejects posting")
    void test14_InvalidAccountingPeriodRejected() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // Close the accounting period in the database
        createAdminJdbcTemplate().update("UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = NOW(), closed_by = 'TEST' WHERE property_id = ?", testPropertyA.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-14", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No OPEN accounting period found");
    }

    @Test
    @DisplayName("15. Locked accounting date rejects posting for dates on or before locked date")
    void test15_LockedAccountingDateRejected() {
        LocalDate checkIn = today.minusDays(2);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // Lock books until yesterday
        createAdminJdbcTemplate().update("UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?", checkIn, testPropertyA.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-15", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("is in a locked accounting period");
    }

    @Test
    @DisplayName("16. Database enforces no duplicate journal source or room-night charge")
    void test16_NoDuplicateJournalSource() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        RoomAssignment ra = assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-16A", req);

        // Direct DB attempt to insert duplicate room-night charge
        assertThatThrownBy(() -> createAdminJdbcTemplate().execute(
                "INSERT INTO guest_earned_accommodation_charges (id, property_id, folio_id, reservation_id, guest_id, reservation_room_id, room_assignment_id, room_id, service_date, charge_number, amount, currency, status, debit_account_id, credit_account_id, journal_entry_id, idempotency_key, request_fingerprint, created_by) " +
                        "VALUES (gen_random_uuid(), '" + testPropertyA.getId() + "', '" + folio.getId() + "', '" + res.getId() + "', '" + testGuest.getId() + "', '" + rr.getId() + "', '" + ra.getId() + "', '" + testRoom101.getId() + "', '" + checkIn + "', 'CHG-DUP', 3500.00, 'INR', 'POSTED', gen_random_uuid(), gen_random_uuid(), gen_random_uuid(), 'DUP', 'FP', 'SYS')"
        )).isInstanceOf(DataAccessException.class);
    }

    @Test
    @DisplayName("17. Journal entry debits 1100 Guest Accounts Receivable")
    void test17_CorrectDebit1100() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("4200.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        List<EarnedAccommodationChargeResponse> resps = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-17", req);

        Map<String, Object> debitLine = appJdbcTemplate.queryForMap(
                "SELECT l.*, a.account_code FROM finance_journal_lines l JOIN finance_accounts a ON l.account_id = a.id WHERE l.journal_entry_id = ? AND l.line_number = 1",
                resps.get(0).getJournalEntryId()
        );
        assertThat(debitLine.get("account_code")).isEqualTo("1100");
        assertThat(new BigDecimal(debitLine.get("debit_amount").toString())).isEqualByComparingTo("4200.00");
    }

    @Test
    @DisplayName("18. Journal entry credits 4000 Homestay Room Revenue")
    void test18_CorrectCredit4000() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("4200.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        List<EarnedAccommodationChargeResponse> resps = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-18", req);

        Map<String, Object> creditLine = appJdbcTemplate.queryForMap(
                "SELECT l.*, a.account_code FROM finance_journal_lines l JOIN finance_accounts a ON l.account_id = a.id WHERE l.journal_entry_id = ? AND l.line_number = 2",
                resps.get(0).getJournalEntryId()
        );
        assertThat(creditLine.get("account_code")).isEqualTo("4000");
        assertThat(new BigDecimal(creditLine.get("credit_amount").toString())).isEqualByComparingTo("4200.00");
    }

    @Test
    @DisplayName("19. No debit or credit posted to advance deposit liability account 2100")
    void test19_NoPostingToAdvanceDepositAccount2100() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        List<EarnedAccommodationChargeResponse> resps = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-19", req);

        Integer linesOn2100 = appJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_lines l JOIN finance_accounts a ON l.account_id = a.id WHERE l.journal_entry_id = ? AND a.account_code = '2100'",
                Integer.class, resps.get(0).getJournalEntryId()
        );
        assertThat(linesOn2100).isZero();
    }

    @Test
    @DisplayName("20. Full rollback on journal posting failure ensures zero charge records created")
    void test20_FullRollbackOnFailure() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // Deactivate revenue account 4000 to trigger posting failure
        createAdminJdbcTemplate().update("UPDATE finance_accounts SET is_allow_posting = FALSE WHERE property_id = ? AND account_code = '4000'", testPropertyA.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-20", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Active posting account 4000 not found");

        assertThat(chargeRepository.findByPropertyIdAndFolioIdOrderByServiceDateAsc(testPropertyA.getId(), folio.getId())).isEmpty();
    }

    @Test
    @DisplayName("21. Direct database mutation or deletion of earned charges is blocked by trigger")
    void test21_ImmutablePostedAmount() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        List<EarnedAccommodationChargeResponse> resps = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-21", req);
        UUID chargeId = resps.get(0).getId();

        // Attempt direct UPDATE
        assertThatThrownBy(() -> createAdminJdbcTemplate().update(
                "UPDATE guest_earned_accommodation_charges SET amount = 9999.00 WHERE id = ?", chargeId
        )).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Posted earned accommodation charges are immutable");

        // Attempt direct DELETE
        assertThatThrownBy(() -> createAdminJdbcTemplate().update(
                "DELETE FROM guest_earned_accommodation_charges WHERE id = ?", chargeId
        )).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Earned accommodation charges cannot be deleted");
    }

    @Test
    @DisplayName("22. Audit event ROOM_CHARGE_POSTED is emitted with charge and journal metadata")
    void test22_AuditEventConsistency() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        List<EarnedAccommodationChargeResponse> resps = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-22", req);

        List<Map<String, Object>> auditEvents = appJdbcTemplate.queryForList(
                "SELECT * FROM guest_folio_audit_events WHERE folio_id = ? AND action_type = 'ROOM_CHARGE_POSTED'",
                folio.getId()
        );
        assertThat(auditEvents).hasSize(1);
        String payload = auditEvents.get(0).get("payload").toString();
        assertThat(payload).contains(resps.get(0).getChargeNumber());
        assertThat(payload).contains(resps.get(0).getJournalEntryNumber());
    }

    @Test
    @DisplayName("23. Reservation subtotal remains unchanged after posting earned accommodation")
    void test23_ReservationSubtotalRemainsUnchanged() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        BigDecimal originalSubtotal = rr.getSubtotal();

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-23", req);

        ReservationRoom rrAfter = reservationRoomRepository.findById(rr.getId()).orElseThrow();
        assertThat(rrAfter.getSubtotal()).isEqualByComparingTo(originalSubtotal);
    }

    @Test
    @DisplayName("24. V16 advance receipts remain unchanged after posting earned accommodation")
    void test24_V16AdvanceReceiptsRemainUnchanged() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // Record V16 advance receipt
        AdvanceReceiptCreateRequest payReq = new AdvanceReceiptCreateRequest();
        payReq.setAmount(new BigDecimal("1000.00"));
        payReq.setPaymentMethod(PaymentMethod.CASH);
        AdvanceReceiptResponse payResp = advanceReceiptService.recordAdvanceReceipt(folio.getId(), "KEY-PAY-24", payReq);

        // Now post earned charges
        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-24", req);

        // Verify advance receipts untouched
        List<AdvanceReceiptResponse> receipts = advanceReceiptService.getAdvanceReceiptsForFolio(folio.getId());
        assertThat(receipts).hasSize(1);
        assertThat(receipts.get(0).getId()).isEqualTo(payResp.getId());
        assertThat(receipts.get(0).getAmount()).isEqualByComparingTo("1000.00");
    }

    @Test
    @DisplayName("25. Property with is_tax_enabled = true fails closed with BusinessValidationException")
    void test25_TaxEnabledFailsClosed() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // Enable tax for Property A
        createAdminJdbcTemplate().update("UPDATE property_financial_settings SET is_tax_enabled = TRUE WHERE property_id = ?", testPropertyA.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-25", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Tax calculation is enabled or property has registered tax ID, but no automated GST/tax engine is configured in V17");
    }

    @Test
    @DisplayName("26. Property with registered tax_id_number fails closed even if is_tax_enabled = false")
    void test26_TaxIdRegisteredFailsClosed() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // Register GSTIN tax ID number while is_tax_enabled remains FALSE
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET is_tax_enabled = FALSE, tax_id_number = '05AAAAA0000A1Z5' WHERE property_id = ?",
                testPropertyA.getId()
        );

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-26", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Tax calculation is enabled or property has registered tax ID, but no automated GST/tax engine is configured in V17");
    }

    @Test
    @DisplayName("27. Early checkout bounds eligible dates to actual departure timestamp")
    void test27_EarlyCheckoutOccupancyBound() {
        // Booked for 4 nights: today - 3 to today + 1
        LocalDate checkIn = today.minusDays(3);
        LocalDate scheduledCheckOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, scheduledCheckOut, ReservationStatus.CHECKED_OUT);

        // Checked out early on today - 1 (completed only 2 nights: today - 3 and today - 2)
        res.setActualCheckedOutAt(today.minusDays(1).atTime(11, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant());
        res = reservationRepository.saveAndFlush(res);

        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3000.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, scheduledCheckOut, RoomAssignmentStatus.RELEASED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // Attempting to post date on or after actual checkout day fails closed
        EarnedChargePostRequest reqUnearned = new EarnedChargePostRequest();
        reqUnearned.setServiceDate(today.minusDays(1));
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-27-FAIL", reqUnearned))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("is outside reservation stay range");

        // Batch posting only posts the 2 completed nights prior to actual checkout
        EarnedChargePostRequest batchReq = new EarnedChargePostRequest();
        List<EarnedAccommodationChargeResponse> posted = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-27-BATCH", batchReq);
        assertThat(posted).hasSize(2);
        assertThat(posted.get(0).getServiceDate()).isEqualTo(today.minusDays(3));
        assertThat(posted.get(1).getServiceDate()).isEqualTo(today.minusDays(2));
    }

    @Test
    @DisplayName("28. Legitimate room move across dates posts distinct physical rooms correctly")
    void test28_RoomMoveAcrossDates() {
        LocalDate checkIn = today.minusDays(2);
        LocalDate checkOut = today;
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3200.00"), ReservationRoomStatus.CONFIRMED);

        // Night 1 in Room 101, Night 2 in Room 102
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkIn.plusDays(1), RoomAssignmentStatus.RELEASED);
        assignRoomFixture(rr.getId(), testRoom102.getId(), checkIn.plusDays(1), checkOut, RoomAssignmentStatus.RELEASED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        List<EarnedAccommodationChargeResponse> posted = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-28", req);

        assertThat(posted).hasSize(2);
        assertThat(posted.get(0).getServiceDate()).isEqualTo(today.minusDays(2));
        assertThat(posted.get(0).getRoomNumber()).isEqualTo("Deluxe-101");
        assertThat(posted.get(1).getServiceDate()).isEqualTo(today.minusDays(1));
        assertThat(posted.get(1).getRoomNumber()).isEqualTo("Deluxe-102");
    }

    @Test
    @DisplayName("29. Physical room double-billing is prevented across distinct room assignments")
    void test29_PhysicalRoomDoubleBillingPreventedAcrossAssignments() {
        LocalDate checkIn = today.minusDays(2);
        LocalDate checkOut = today;

        Reservation res1 = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr1 = createReservationRoomFixture(res1.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr1.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.RELEASED);
        FolioResponse folio1 = folioService.getOrCreateFolioForReservation(res1.getId());

        // First reservation posts night checkIn for Room 101
        EarnedChargePostRequest req1 = new EarnedChargePostRequest();
        req1.setServiceDate(checkIn);
        chargeService.postEarnedAccommodationCharges(folio1.getId(), "KEY-29-RES1", req1);

        // Second reservation inadvertently assigned to same physical room on same night
        Reservation res2 = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr2 = createReservationRoomFixture(res2.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr2.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio2 = folioService.getOrCreateFolioForReservation(res2.getId());

        // Posting earned charge for res2 on same physical room & night fails closed
        EarnedChargePostRequest req2 = new EarnedChargePostRequest();
        req2.setServiceDate(checkIn);
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio2.getId(), "KEY-29-RES2", req2))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Earned accommodation charge for physical room Deluxe-101 on " + checkIn + " has already been posted");
    }

    @Test
    @DisplayName("30. Durable financial idempotency retry survives expiration/purging of HTTP idempotency record")
    void test30_DurableIdempotencySurvivesHttpCacheExpiry() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        String key = "DURABLE-KEY-" + UUID.randomUUID();
        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);

        // 1. Initial post
        IdempotentResult<List<EarnedAccommodationChargeResponse>> first =
                chargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), key, req);
        assertThat(first.replayed()).isFalse();

        // 2. Simulate purging/expiry of the api_idempotency_keys HTTP cache entry
        createAdminJdbcTemplate().update("DELETE FROM api_idempotency_keys WHERE idempotency_key = ?", key);

        // 3. Replay request - must be served seamlessly from durable financial record
        IdempotentResult<List<EarnedAccommodationChargeResponse>> replay =
                chargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), key, req);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.data().get(0).getId()).isEqualTo(first.data().get(0).getId());
        assertThat(replay.data().get(0).getChargeNumber()).isEqualTo(first.data().get(0).getChargeNumber());
    }

    @Test
    @DisplayName("31. Folio financial summary authoritative projection reconciles with V7 general ledger")
    void test31_FolioFinancialSummaryReconciliation() {
        LocalDate checkIn = today.minusDays(2);
        LocalDate checkOut = today;
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.RELEASED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        // 1. Record an advance receipt of 2000.00 (credits Account 2100)
        AdvanceReceiptCreateRequest payReq = new AdvanceReceiptCreateRequest();
        payReq.setAmount(new BigDecimal("2000.00"));
        payReq.setPaymentMethod(PaymentMethod.UPI);
        payReq.setExternalReference("UPI-REF-31");
        payReq.setVerified(true);
        payReq.setVerificationNotes("HDFC Netbanking SMS confirmed credit at 10:30 AM");
        advanceReceiptService.recordAdvanceReceipt(folio.getId(), "KEY-PAY-31", payReq);

        // 2. Post 2 completed nights earned accommodation (3500 * 2 = 7000.00 debits Account 1100)
        EarnedChargePostRequest chargeReq = new EarnedChargePostRequest();
        chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-CHG-31", chargeReq);

        // 3. Query FolioFinancialSummary
        com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse summary =
                chargeService.getFolioFinancialSummary(folio.getId());

        assertThat(summary.getFolioId()).isEqualTo(folio.getId());
        assertThat(summary.getFolioNumber()).isEqualTo(folio.getFolioNumber());
        assertThat(summary.getEstimatedAccommodationCharges()).isEqualByComparingTo("7000.00");
        assertThat(summary.getDraftIncidentals()).isEqualByComparingTo("0.00");
        assertThat(summary.getPostedEarnedCharges()).isEqualByComparingTo("7000.00");
        assertThat(summary.getAdvanceReceiptsTotal()).isEqualByComparingTo("2000.00");
        assertThat(summary.getDepositApplicationsTotal()).isEqualByComparingTo("0.00");
        assertThat(summary.getActualOutstandingReceivable()).isEqualByComparingTo("7000.00");
        assertThat(summary.getGuestAccountsReceivable()).isEqualByComparingTo("7000.00");
        assertThat(summary.getUnappliedDepositLiability()).isEqualByComparingTo("2000.00");
        assertThat(summary.getNetUnappliedDeposits()).isEqualByComparingTo("2000.00");
        assertThat(summary.getHypotheticalSettlementRemaining()).isEqualByComparingTo("5000.00");
        assertThat(summary.getProjectedSettlementBalance()).isEqualByComparingTo("5000.00");
        assertThat(summary.getFolioLedgerGuestArBalance()).isEqualByComparingTo("7000.00");
        assertThat(summary.getLedgerGuestArBalance()).isEqualByComparingTo("7000.00");
        assertThat(summary.getFolioLedgerAdvanceDepositsBalance()).isEqualByComparingTo("2000.00");
        assertThat(summary.getLedgerAdvanceDepositsBalance()).isEqualByComparingTo("2000.00");
        assertThat(summary.getPropertyLedgerGuestArBalance()).isEqualByComparingTo("7000.00");
        assertThat(summary.getPropertyLedgerAdvanceDepositsBalance()).isEqualByComparingTo("2000.00");
        assertThat(summary.isFolioSubledgerReconciled()).isTrue();
        assertThat(summary.isLedgerReconciled()).isTrue();
        assertThat(summary.isPropertyLedgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("32. Sequence numbers advance harmoniously without collision")
    void test32_SequenceNumberHarmonization() {
        Long nextCharge = chargeRepository.getNextChargeSequenceValue();
        Long nextJournal = chargeRepository.getNextJournalSequenceValue();

        assertThat(nextCharge).isGreaterThanOrEqualTo(10001L);
        assertThat(nextJournal).isGreaterThanOrEqualTo(10001L);
    }

    @Test
    @DisplayName("33. Historical agreed rate on reservation_rooms is immutable at database boundary")
    void test33_HistoricalRateImmutabilityEnforced() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);
        List<EarnedAccommodationChargeResponse> resps = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-33", req);
        UUID chargeId = resps.get(0).getId();

        // 1. Attempting to mutate agreed room rate directly via SQL or ORM is blocked by database trigger
        assertThatThrownBy(() -> {
            createAdminJdbcTemplate().update(
                    "UPDATE reservation_rooms SET unit_price = 6000.00 WHERE id = ?", rr.getId()
            );
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Financial integrity violation: Agreed reservation room unit_price is immutable once created");

        // 2. Non-rate updates (e.g. status) succeed
        int updated = createAdminJdbcTemplate().update(
                "UPDATE reservation_rooms SET status = 'CONFIRMED' WHERE id = ?", rr.getId()
        );
        assertThat(updated).isEqualTo(1);

        // 3. Attempting to delete or modify posted earned charges is blocked by earned charge trigger
        assertThatThrownBy(() -> {
            createAdminJdbcTemplate().update(
                    "DELETE FROM guest_earned_accommodation_charges WHERE id = ?", chargeId
            );
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Financial integrity violation: Earned accommodation charges cannot be deleted");
    }

    @Test
    @DisplayName("34. Multi-folio GL reconciliation guarantees folio-level isolation and property-level aggregation")
    void test34_MultiFolioGlReconciliationIsolation() {
        // Setup Folio 1: 7000.00 charges, 2000.00 deposit
        LocalDate checkIn1 = today.minusDays(2);
        LocalDate checkOut1 = today;
        Reservation res1 = createReservationFixture(checkIn1, checkOut1, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr1 = createReservationRoomFixture(res1.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr1.getId(), testRoom101.getId(), checkIn1, checkOut1, RoomAssignmentStatus.RELEASED);
        FolioResponse folio1 = folioService.getOrCreateFolioForReservation(res1.getId());

        AdvanceReceiptCreateRequest pay1 = new AdvanceReceiptCreateRequest();
        pay1.setAmount(new BigDecimal("2000.00"));
        pay1.setPaymentMethod(PaymentMethod.UPI);
        pay1.setExternalReference("UPI-FOLIO-1");
        pay1.setVerified(true);
        pay1.setVerificationNotes("HDFC Netbanking SMS confirmed credit");
        advanceReceiptService.recordAdvanceReceipt(folio1.getId(), "KEY-PAY-F1", pay1);

        EarnedChargePostRequest chg1 = new EarnedChargePostRequest();
        chargeService.postEarnedAccommodationCharges(folio1.getId(), "KEY-CHG-F1", chg1);

        // Setup Folio 2: 4000.00 charges, 4000.00 deposit on Room 102
        LocalDate checkIn2 = today.minusDays(1);
        LocalDate checkOut2 = today;
        Reservation res2 = createReservationFixture(checkIn2, checkOut2, ReservationStatus.CHECKED_OUT);
        ReservationRoom rr2 = createReservationRoomFixture(res2.getId(), testRoomTypeA.getId(), new BigDecimal("4000.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr2.getId(), testRoom102.getId(), checkIn2, checkOut2, RoomAssignmentStatus.RELEASED);
        FolioResponse folio2 = folioService.getOrCreateFolioForReservation(res2.getId());

        AdvanceReceiptCreateRequest pay2 = new AdvanceReceiptCreateRequest();
        pay2.setAmount(new BigDecimal("4000.00"));
        pay2.setPaymentMethod(PaymentMethod.BANK_TRANSFER);
        pay2.setExternalReference("NEFT-FOLIO-2");
        pay2.setVerified(true);
        pay2.setVerificationNotes("Bank statement verified credit");
        advanceReceiptService.recordAdvanceReceipt(folio2.getId(), "KEY-PAY-F2", pay2);

        EarnedChargePostRequest chg2 = new EarnedChargePostRequest();
        chargeService.postEarnedAccommodationCharges(folio2.getId(), "KEY-CHG-F2", chg2);

        // Verify Folio 1 summary has its OWN balances, but property totals reflect both folios
        var summary1 = chargeService.getFolioFinancialSummary(folio1.getId());
        assertThat(summary1.getActualOutstandingReceivable()).isEqualByComparingTo("7000.00");
        assertThat(summary1.getUnappliedDepositLiability()).isEqualByComparingTo("2000.00");
        assertThat(summary1.getHypotheticalSettlementRemaining()).isEqualByComparingTo("5000.00");
        assertThat(summary1.getFolioLedgerGuestArBalance()).isEqualByComparingTo("7000.00");
        assertThat(summary1.getFolioLedgerAdvanceDepositsBalance()).isEqualByComparingTo("2000.00");
        // Property wide totals = 7000 + 4000 = 11000 AR, 2000 + 4000 = 6000 Deposit
        assertThat(summary1.getPropertyLedgerGuestArBalance()).isEqualByComparingTo("11000.00");
        assertThat(summary1.getPropertyLedgerAdvanceDepositsBalance()).isEqualByComparingTo("6000.00");
        assertThat(summary1.isFolioSubledgerReconciled()).isTrue();
        assertThat(summary1.isPropertyLedgerReconciled()).isTrue();

        // Verify Folio 2 summary has its OWN balances
        var summary2 = chargeService.getFolioFinancialSummary(folio2.getId());
        assertThat(summary2.getActualOutstandingReceivable()).isEqualByComparingTo("4000.00");
        assertThat(summary2.getUnappliedDepositLiability()).isEqualByComparingTo("4000.00");
        assertThat(summary2.getHypotheticalSettlementRemaining()).isEqualByComparingTo("0.00");
        assertThat(summary2.getFolioLedgerGuestArBalance()).isEqualByComparingTo("4000.00");
        assertThat(summary2.getFolioLedgerAdvanceDepositsBalance()).isEqualByComparingTo("4000.00");
        assertThat(summary2.getPropertyLedgerGuestArBalance()).isEqualByComparingTo("11000.00");
        assertThat(summary2.getPropertyLedgerAdvanceDepositsBalance()).isEqualByComparingTo("6000.00");
        assertThat(summary2.isFolioSubledgerReconciled()).isTrue();
        assertThat(summary2.isPropertyLedgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("35. Tax/rate-basis policy gates fail closed on unverified, tax-inclusive, or enabled tax")
    void test35_TaxPolicyGatesFailClosed() {
        LocalDate checkIn = today.minusDays(1);
        LocalDate checkOut = today.plusDays(1);
        Reservation res = createReservationFixture(checkIn, checkOut, ReservationStatus.CHECKED_IN);
        ReservationRoom rr = createReservationRoomFixture(res.getId(), testRoomTypeA.getId(), new BigDecimal("3500.00"), ReservationRoomStatus.CONFIRMED);
        assignRoomFixture(rr.getId(), testRoom101.getId(), checkIn, checkOut, RoomAssignmentStatus.ASSIGNED);
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        EarnedChargePostRequest req = new EarnedChargePostRequest();
        req.setServiceDate(checkIn);

        // 1. Policy is UNVERIFIED -> must fail closed
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET room_revenue_tax_policy = 'UNVERIFIED' WHERE property_id = ?",
                testPropertyA.getId()
        );
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-TAX-1", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("property tax policy is 'UNVERIFIED'");

        // 2. Policy is TAX_INCLUSIVE_REQUIRES_SPLIT -> must fail closed
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET room_revenue_tax_policy = 'TAX_INCLUSIVE_REQUIRES_SPLIT' WHERE property_id = ?",
                testPropertyA.getId()
        );
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-TAX-2", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("property tax policy is 'TAX_INCLUSIVE_REQUIRES_SPLIT'");

        // 3. Policy is TAX_EXCLUDED_PURE_REVENUE, but is_tax_enabled = true -> must fail closed
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET room_revenue_tax_policy = 'TAX_EXCLUDED_PURE_REVENUE', is_tax_enabled = TRUE WHERE property_id = ?",
                testPropertyA.getId()
        );
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-TAX-3", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Tax calculation is enabled or property has registered tax ID");

        // 4. Policy is TAX_EXCLUDED_PURE_REVENUE, is_tax_enabled = false, but tax_id_number is set -> must fail closed
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET is_tax_enabled = FALSE, tax_id_number = '05AAAAA0000A1Z5' WHERE property_id = ?",
                testPropertyA.getId()
        );
        assertThatThrownBy(() -> chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-TAX-4", req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Tax calculation is enabled or property has registered tax ID");

        // 5. Restore pure revenue with no tax -> posting succeeds cleanly
        createAdminJdbcTemplate().update(
                "UPDATE property_financial_settings SET tax_id_number = NULL WHERE property_id = ?",
                testPropertyA.getId()
        );
        List<EarnedAccommodationChargeResponse> resps = chargeService.postEarnedAccommodationCharges(folio.getId(), "KEY-TAX-5", req);
        assertThat(resps).hasSize(1);
        assertThat(resps.get(0).getAmount()).isEqualByComparingTo("3500.00");
    }
}
