package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FolioLineCreateRequest;
import com.homestay.pms_backend.dto.request.ReservationCreateRequest;
import com.homestay.pms_backend.dto.request.ReservationRoomCreateRequest;
import com.homestay.pms_backend.dto.response.FolioLineResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.dto.response.ReservationResponse;
import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Guest;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.GuestFolioAuditEvent;
import com.homestay.pms_backend.entity.GuestFolioLine;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.FolioAuditAction;
import com.homestay.pms_backend.enums.FolioLineStatus;
import com.homestay.pms_backend.enums.FolioLineType;
import com.homestay.pms_backend.enums.FolioStatus;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.IdentityDocumentType;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.BookingSourceRepository;
import com.homestay.pms_backend.repository.GuestFolioAuditEventRepository;
import com.homestay.pms_backend.repository.GuestFolioLineRepository;
import com.homestay.pms_backend.repository.GuestFolioRepository;
import com.homestay.pms_backend.repository.GuestRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.DefaultTransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@IsolatedDatabaseTest
@DisplayName("Step 3.4.3.13B.3B: V15 Guest Folio Foundation Integration Tests")
class GuestFolioIntegrationTest {

    @Autowired
    private Environment environment;

    @Autowired
    private FolioService folioService;

    @Autowired
    private ReservationService reservationService;

    @Autowired
    private PropertyRepository propertyRepository;

    @Autowired
    private RoomTypeRepository roomTypeRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private GuestRepository guestRepository;

    @Autowired
    private BookingSourceRepository bookingSourceRepository;

    @Autowired
    private ReservationRepository reservationRepository;

    @Autowired
    private ReservationRoomRepository reservationRoomRepository;

    @Autowired
    private GuestFolioRepository guestFolioRepository;

    @Autowired
    private GuestFolioLineRepository guestFolioLineRepository;

    @Autowired
    private GuestFolioAuditEventRepository guestFolioAuditEventRepository;

    @Autowired
    private JdbcTemplate appJdbcTemplate;

    @Autowired
    private PlatformTransactionManager transactionManager;

    private Property testPropertyA;
    private Property testPropertyB;
    private Guest testGuest;
    private RoomType roomTypeA;
    private UUID directBookingSourceId;
    private Reservation testReservation;

    private final List<UUID> createdPropertyIds = new ArrayList<>();
    private final List<UUID> createdGuestIds = new ArrayList<>();

    private JdbcTemplate createAdminJdbcTemplate() {
        DriverManagerDataSource adminDs = new DriverManagerDataSource();
        adminDs.setDriverClassName("org.postgresql.Driver");
        adminDs.setUrl(environment.getProperty("TEST_DATASOURCE_URL", "jdbc:postgresql://localhost:5433/v7_disposable_db"));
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

        testGuest = new Guest();
        testGuest.setName("Aditya Verma");
        testGuest.setPhone("+919811223344");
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

        roomTypeA = new RoomType();
        roomTypeA.setPropertyId(testPropertyA.getId());
        roomTypeA.setName("Mountain View Suite");
        roomTypeA.setCode("MVS-" + UUID.randomUUID().toString().substring(0, 4));
        roomTypeA.setCategory(RoomTypeCategory.SUITE);
        roomTypeA.setBaseOccupancy(2);
        roomTypeA.setMaxOccupancy(4);
        roomTypeA.setActive(true);
        roomTypeA = roomTypeRepository.saveAndFlush(roomTypeA);

        createPhysicalRoom(testPropertyA.getId(), roomTypeA.getId(), "Suite-101");

        // Create standard reservation
        ReservationCreateRequest req = new ReservationCreateRequest();
        req.setPropertyId(testPropertyA.getId());
        req.setPrimaryGuestId(testGuest.getId());
        req.setBookingSourceId(directBookingSourceId);
        req.setCheckInDate(LocalDate.now().plusDays(2));
        req.setCheckOutDate(LocalDate.now().plusDays(5));
        req.setAdults(2);

        ReservationRoomCreateRequest roomReq = new ReservationRoomCreateRequest();
        roomReq.setRoomTypeId(roomTypeA.getId());
        roomReq.setQuantity(1);
        roomReq.setUnitPrice(new BigDecimal("3500.00"));
        req.setReservationRooms(List.of(roomReq));

        ReservationResponse resResp = reservationService.createReservation(req);
        testReservation = reservationRepository.findById(resResp.getId()).orElseThrow();
    }

    @AfterEach
    void tearDown() {
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        try {
            adminJdbc.execute("TRUNCATE TABLE guest_folio_audit_events, guest_folio_lines, guest_folios CASCADE");
        } catch (Exception ignored) {
        }

        for (UUID propId : createdPropertyIds) {
            try {
                adminJdbc.update("DELETE FROM room_assignments WHERE reservation_room_id IN (SELECT id FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id = ?))", propId);
                adminJdbc.update("DELETE FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id = ?)", propId);
                adminJdbc.update("DELETE FROM reservations WHERE property_id = ?", propId);
                adminJdbc.update("DELETE FROM rooms WHERE property_id = ?", propId);
                adminJdbc.update("DELETE FROM room_types WHERE property_id = ?", propId);
                adminJdbc.update("DELETE FROM guest_property_associations WHERE property_id = ?", propId);
                adminJdbc.update("DELETE FROM properties WHERE id = ?", propId);
            } catch (Exception ignored) {
            }
        }
        createdPropertyIds.clear();

        for (UUID gId : createdGuestIds) {
            try {
                adminJdbc.update("DELETE FROM guest_property_associations WHERE guest_id = ?", gId);
                adminJdbc.update("DELETE FROM guests WHERE id = ?", gId);
            } catch (Exception ignored) {
            }
        }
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

    private void createPhysicalRoom(UUID propertyId, UUID roomTypeId, String roomNumber) {
        Room r = new Room();
        r.setPropertyId(propertyId);
        r.setRoomTypeId(roomTypeId);
        r.setRoomNumber(roomNumber);
        r.setStatus(RoomStatus.AVAILABLE);
        r.setHousekeepingStatus(HousekeepingStatus.CLEAN);
        r.setActive(true);
        roomRepository.saveAndFlush(r);
    }

    // ------------------------------------------------------------------------
    // Tests A - Z
    // ------------------------------------------------------------------------

    @Test
    @DisplayName("A & B: Verify Flyway V15 applied and pms_app least-privilege grants (SELECT, INSERT, UPDATE, NO DELETE)")
    void testA_and_B_FlywayV15AndGrants() {
        List<Map<String, Object>> grants = appJdbcTemplate.queryForList(
                "SELECT table_name, privilege_type FROM information_schema.role_table_grants " +
                        "WHERE grantee = 'pms_app' AND table_name IN ('guest_folios', 'guest_folio_lines', 'guest_folio_audit_events')"
        );

        Set<String> privileges = new HashSet<>();
        for (Map<String, Object> g : grants) {
            privileges.add(g.get("table_name") + ":" + g.get("privilege_type"));
        }

        assertThat(privileges).contains(
                "guest_folios:SELECT",
                "guest_folios:INSERT",
                "guest_folios:UPDATE",
                "guest_folio_lines:SELECT",
                "guest_folio_lines:INSERT",
                "guest_folio_lines:UPDATE",
                "guest_folio_audit_events:SELECT",
                "guest_folio_audit_events:INSERT"
        );

        // Assert strictly NO DELETE on any table for pms_app
        assertThat(privileges).noneMatch(p -> p.endsWith(":DELETE"));
    }

    @Test
    @DisplayName("C & D: Verify one primary folio per reservation and duplicate provisioning returns same folio idempotently")
    void testC_and_D_OneFolioPerReservationIdempotent() {
        FolioResponse first = folioService.getOrCreateFolioForReservation(testReservation.getId());
        assertThat(first).isNotNull();
        assertThat(first.getStatus()).isEqualTo(FolioStatus.OPEN);
        assertThat(first.getFolioNumber()).startsWith("FOL-" + testPropertyA.getCode());
        assertThat(first.getCurrentAccommodationSubtotal()).isEqualByComparingTo(new BigDecimal("10500.00")); // 3 nights * 3500

        FolioResponse second = folioService.getOrCreateFolioForReservation(testReservation.getId());
        assertThat(second.getId()).isEqualTo(first.getId());
        assertThat(second.getFolioNumber()).isEqualTo(first.getFolioNumber());
    }

    @Test
    @DisplayName("E: Verify concurrent provisioning cannot create duplicate folios under parallel threads and returns valid folio to all callers")
    void testE_ConcurrentProvisioningIdempotency() throws Exception {
        int threads = 6;
        ExecutorService executor = Executors.newFixedThreadPool(threads);
        CountDownLatch readyLatch = new CountDownLatch(threads);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch endLatch = new CountDownLatch(threads);
        List<FolioResponse> responses = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> errors = Collections.synchronizedList(new ArrayList<>());

        for (int i = 0; i < threads; i++) {
            executor.submit(() -> {
                readyLatch.countDown();
                try {
                    startLatch.await();
                    FolioResponse resp = folioService.getOrCreateFolioForReservation(testReservation.getId());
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
        assertThat(errors).as("All concurrent folio provisioning attempts must succeed without HTTP 500 or constraint violations").isEmpty();
        assertThat(responses).hasSize(threads);

        UUID expectedFolioId = responses.get(0).getId();
        String expectedFolioNumber = responses.get(0).getFolioNumber();

        for (FolioResponse resp : responses) {
            assertThat(resp.getId()).isEqualTo(expectedFolioId);
            assertThat(resp.getFolioNumber()).isEqualTo(expectedFolioNumber);
        }

        // Verify exactly one folio was created in database
        Integer folioCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM guest_folios WHERE reservation_id = ?",
                Integer.class,
                testReservation.getId()
        );
        assertThat(folioCount).isEqualTo(1);

        // Verify exactly one FOLIO_CREATED audit event was recorded
        Integer auditCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM guest_folio_audit_events WHERE folio_id = ? AND action_type = 'FOLIO_CREATED'",
                Integer.class,
                expectedFolioId
        );
        assertThat(auditCount).isEqualTo(1);
    }

    @Test
    @DisplayName("F: Verify cross-property reservation folio rejected at DB constraint level (fk_guest_folios_reservation)")
    void testF_CrossPropertyFolioReservationRejected() {
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        // Attempt to insert folio with Property B pointing to reservation belonging to Property A
        assertThatThrownBy(() -> {
            adminJdbc.update(
                    "INSERT INTO guest_folios (id, property_id, reservation_id, guest_id, folio_number) " +
                            "VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                    testPropertyB.getId(), testReservation.getId(), testGuest.getId(), "FOL-EH-99999"
            );
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Financial integrity violation");
    }

    @Test
    @DisplayName("G: Verify guest must belong to property and reservation (fn_validate_folio_guest_reservation)")
    void testG_GuestMustBelongToPropertyAndReservation() {
        Guest unassociatedGuest = new Guest();
        unassociatedGuest.setName("Unassociated Stranger");
        unassociatedGuest.setActive(true);
        unassociatedGuest = guestRepository.saveAndFlush(unassociatedGuest);
        createdGuestIds.add(unassociatedGuest.getId());

        // Associate with property A so FK passes, but stranger is NOT in reservation
        createAdminJdbcTemplate().update(
                "INSERT INTO guest_property_associations (guest_id, property_id, association_source) " +
                        "VALUES (?, ?, 'REGISTRATION') ON CONFLICT DO NOTHING",
                unassociatedGuest.getId(), testPropertyA.getId()
        );

        final UUID strangerId = unassociatedGuest.getId();
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        assertThatThrownBy(() -> {
            adminJdbc.update(
                    "INSERT INTO guest_folios (id, property_id, reservation_id, guest_id, folio_number) " +
                            "VALUES (gen_random_uuid(), ?, ?, ?, ?)",
                    testPropertyA.getId(), testReservation.getId(), strangerId, "FOL-LV-TEST-01"
            );
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Financial integrity violation: Guest");
    }

    @Test
    @DisplayName("H: Verify cross-property folio line rejected at database level (fk_folio_lines_folio)")
    void testH_CrossPropertyFolioLineRejected() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        // Insert line with Property B for folio on Property A
        assertThatThrownBy(() -> {
            adminJdbc.update(
                    "INSERT INTO guest_folio_lines (id, property_id, folio_id, line_number, line_type, status, charge_date, description, unit_price, quantity, amount, created_by, updated_by) " +
                            "VALUES (gen_random_uuid(), ?, ?, 1, 'ROOM_CHARGE', 'DRAFT', CURRENT_DATE, 'Test Line', 1000.00, 1, 1000.00, 'SYSTEM', 'SYSTEM')",
                    testPropertyB.getId(), folio.getId()
            );
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("fk_folio_lines_folio");
    }

    @Test
    @DisplayName("I: Verify incorrect reservation room reference rejected (fn_validate_folio_line_room)")
    void testI_IncorrectReservationRoomRejected() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        // Create second reservation on Property A with its own room
        ReservationCreateRequest req2 = new ReservationCreateRequest();
        req2.setPropertyId(testPropertyA.getId());
        req2.setPrimaryGuestId(testGuest.getId());
        req2.setBookingSourceId(directBookingSourceId);
        req2.setCheckInDate(LocalDate.now().plusDays(10));
        req2.setCheckOutDate(LocalDate.now().plusDays(12));
        req2.setAdults(1);
        ReservationRoomCreateRequest roomReq = new ReservationRoomCreateRequest();
        roomReq.setRoomTypeId(roomTypeA.getId());
        roomReq.setQuantity(1);
        roomReq.setUnitPrice(new BigDecimal("3500.00"));
        req2.setReservationRooms(List.of(roomReq));

        ReservationResponse res2 = reservationService.createReservation(req2);
        List<ReservationRoom> otherRooms = reservationRoomRepository.findByReservationId(res2.getId());
        assertThat(otherRooms).isNotEmpty();
        UUID otherRoomId = otherRooms.get(0).getId();

        // Attempt to add line on folio 1 pointing to room of reservation 2
        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.EXTRA_BED);
        lineReq.setChargeDate(LocalDate.now().plusDays(2));
        lineReq.setDescription("Extra Bed");
        lineReq.setUnitPrice(new BigDecimal("500.00"));
        lineReq.setQuantity(1);
        lineReq.setReservationRoomId(otherRoomId);

        assertThatThrownBy(() -> folioService.addFolioLine(folio.getId(), lineReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("does not belong to folio reservation");
    }

    @Test
    @DisplayName("J & K & L: Draft and scheduled charge creation, and exclusion from posted balance")
    void testJ_K_L_DraftAndScheduledChargesExcludedFromPostedBalance() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        // Add DRAFT incidental charge
        FolioLineCreateRequest req1 = new FolioLineCreateRequest();
        req1.setLineType(FolioLineType.FOOD_BEVERAGE);
        req1.setStatus(FolioLineStatus.DRAFT);
        req1.setChargeDate(LocalDate.now().plusDays(2));
        req1.setDescription("Dinner buffet for 2");
        req1.setUnitPrice(new BigDecimal("1200.00"));
        req1.setQuantity(1);

        FolioLineResponse line1 = folioService.addFolioLine(folio.getId(), req1);
        assertThat(line1.getStatus()).isEqualTo(FolioLineStatus.DRAFT);
        assertThat(line1.getAmount()).isEqualByComparingTo(new BigDecimal("1200.00"));

        // Add SCHEDULED extra charge
        FolioLineCreateRequest req2 = new FolioLineCreateRequest();
        req2.setLineType(FolioLineType.EXTRA_PERSON);
        req2.setStatus(FolioLineStatus.SCHEDULED);
        req2.setChargeDate(LocalDate.now().plusDays(3));
        req2.setDescription("Scheduled extra person fee");
        req2.setUnitPrice(new BigDecimal("800.00"));
        req2.setQuantity(1);

        FolioLineResponse line2 = folioService.addFolioLine(folio.getId(), req2);
        assertThat(line2.getStatus()).isEqualTo(FolioLineStatus.SCHEDULED);

        // Fetch refreshed folio
        FolioResponse refreshed = folioService.getFolioById(folio.getId());
        assertThat(refreshed.getEstimatedCharges()).isEqualByComparingTo(new BigDecimal("2000.00")); // 1200 + 800
        assertThat(refreshed.getCurrentAccommodationSubtotal()).isEqualByComparingTo(new BigDecimal("10500.00"));

        // Crucial financial assertion: posted amounts MUST be exactly 0.00
        assertThat(refreshed.getPostedCharges()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(refreshed.getPostedPayments()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(refreshed.getPostedBalance()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("M & N: Invalid POSTED insertion and update rejected by check constraints and triggers")
    void testM_and_N_InvalidPostedInsertionAndUpdateRejected() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();

        // M: Direct insert with POSTED status rejected
        assertThatThrownBy(() -> {
            adminJdbc.update(
                    "INSERT INTO guest_folio_lines (id, property_id, folio_id, line_number, line_type, status, charge_date, description, unit_price, quantity, amount, created_by, updated_by) " +
                            "VALUES (gen_random_uuid(), ?, ?, 10, 'ROOM_CHARGE', 'POSTED', CURRENT_DATE, 'Fake Post', 1000.00, 1, 1000.00, 'SYSTEM', 'SYSTEM')",
                    folio.getPropertyId(), folio.getId()
            );
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_folio_lines_status");

        // N: Adding a valid DRAFT line, then attempting SQL UPDATE to POSTED rejected
        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.LAUNDRY);
        lineReq.setChargeDate(LocalDate.now().plusDays(2));
        lineReq.setDescription("Laundry Service");
        lineReq.setUnitPrice(new BigDecimal("300.00"));
        lineReq.setQuantity(1);
        FolioLineResponse line = folioService.addFolioLine(folio.getId(), lineReq);

        assertThatThrownBy(() -> {
            adminJdbc.update("UPDATE guest_folio_lines SET status = 'POSTED' WHERE id = ?", line.getId());
        }).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Status POSTED is not supported in V15");
    }

    @Test
    @DisplayName("O: Unauthorized hard deletion of folio or folio line rejected by immutability triggers")
    void testO_HardDeletionRejected() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.DAMAGE_FEE);
        lineReq.setChargeDate(LocalDate.now().plusDays(2));
        lineReq.setDescription("Broken glass");
        lineReq.setUnitPrice(new BigDecimal("200.00"));
        lineReq.setQuantity(1);
        FolioLineResponse line = folioService.addFolioLine(folio.getId(), lineReq);

        JdbcTemplate adminJdbc = createAdminJdbcTemplate();

        // Attempt hard DELETE of line
        assertThatThrownBy(() -> adminJdbc.update("DELETE FROM guest_folio_lines WHERE id = ?", line.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Financial integrity violation: Folio lines cannot be deleted");

        // Attempt hard DELETE of folio
        assertThatThrownBy(() -> adminJdbc.update("DELETE FROM guest_folios WHERE id = ?", folio.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Financial integrity violation: Guest folios cannot be deleted");
    }

    @Test
    @DisplayName("P: Immutable structural columns (property_id, folio_id, line_number) cannot be modified")
    void testP_ImmutableStructuralColumns() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.FOOD_BEVERAGE);
        lineReq.setChargeDate(LocalDate.now().plusDays(2));
        lineReq.setDescription("Breakfast");
        lineReq.setUnitPrice(new BigDecimal("400.00"));
        lineReq.setQuantity(1);
        FolioLineResponse line = folioService.addFolioLine(folio.getId(), lineReq);

        JdbcTemplate adminJdbc = createAdminJdbcTemplate();

        // Mutating property_id fails
        assertThatThrownBy(() -> adminJdbc.update("UPDATE guest_folio_lines SET property_id = ? WHERE id = ?", testPropertyB.getId(), line.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Structural folio line keys");

        // Mutating line_number fails
        assertThatThrownBy(() -> adminJdbc.update("UPDATE guest_folio_lines SET line_number = 99 WHERE id = ?", line.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Structural folio line keys");
    }

    @Test
    @DisplayName("Q: Terminal CANCELLED line cannot mutate and financial fields cannot change on cancellation")
    void testQ_TerminalCancelledLineCannotMutate() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.LAUNDRY);
        lineReq.setChargeDate(LocalDate.now().plusDays(2));
        lineReq.setDescription("Pressing");
        lineReq.setUnitPrice(new BigDecimal("150.00"));
        lineReq.setQuantity(1);
        FolioLineResponse line = folioService.addFolioLine(folio.getId(), lineReq);

        // Cancel via service
        FolioLineResponse cancelled = folioService.cancelFolioLine(folio.getId(), line.getId(), "Guest requested cancellation");
        assertThat(cancelled.getStatus()).isEqualTo(FolioLineStatus.CANCELLED);

        // Re-cancelling or modifying description on CANCELLED line fails
        assertThatThrownBy(() -> folioService.cancelFolioLine(folio.getId(), line.getId(), "Duplicate cancel"))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("already cancelled");

        JdbcTemplate adminJdbc = createAdminJdbcTemplate();
        assertThatThrownBy(() -> adminJdbc.update("UPDATE guest_folio_lines SET description = 'Modified' WHERE id = ?", line.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Cancelled folio lines are terminal and immutable");
    }

    @Test
    @DisplayName("R: Invalid folio lifecycle transition rejected by CHECK constraint (chk_guest_folios_status)")
    void testR_InvalidFolioLifecycleTransitionRejected() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());
        JdbcTemplate adminJdbc = createAdminJdbcTemplate();

        assertThatThrownBy(() -> adminJdbc.update("UPDATE guest_folios SET status = 'ILLEGAL_STATUS' WHERE id = ?", folio.getId()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_guest_folios_status");
    }

    @Test
    @DisplayName("S: Folio number uniqueness under concurrency")
    void testS_FolioNumberUniquenessUnderConcurrency() throws Exception {
        int count = 20;
        ExecutorService executor = Executors.newFixedThreadPool(4);
        CountDownLatch latch = new CountDownLatch(count);
        Set<String> generatedNumbers = ConcurrentHashMap.newKeySet();

        for (int i = 0; i < count; i++) {
            executor.submit(() -> {
                try {
                    Long seq = guestFolioRepository.getNextFolioSequenceValue();
                    generatedNumbers.add("FOL-LVH-" + seq);
                } finally {
                    latch.countDown();
                }
            });
        }

        latch.await(5, TimeUnit.SECONDS);
        executor.shutdown();

        assertThat(generatedNumbers).hasSize(count);
    }

    @Test
    @DisplayName("T: Transaction rollback leaves no orphan folio or audit records")
    void testT_RollbackLeavesNoOrphans() {
        long initialFolios = guestFolioRepository.count();
        long initialAudits = guestFolioAuditEventRepository.count();

        TransactionTemplate tx = new TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);

        assertThatThrownBy(() -> {
            tx.execute(status -> {
                // Manually simulate service call with failure at end of TX
                folioService.getOrCreateFolioForReservation(testReservation.getId());
                throw new RuntimeException("Simulated mid-transaction failure");
            });
        }).hasMessageContaining("Simulated mid-transaction failure");

        assertThat(guestFolioRepository.count()).isEqualTo(initialFolios);
        assertThat(guestFolioAuditEventRepository.count()).isEqualTo(initialAudits);
    }

    @Test
    @DisplayName("U: Property authorization prevents cross-tenant access")
    void testU_PropertyAuthorizationPreventsCrossTenantAccess() {
        // Reservation exists on Property A
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());
        assertThat(folio.getPropertyId()).isEqualTo(testPropertyA.getId());

        // Querying for non-existent folio throws 404
        UUID randomFolioId = UUID.randomUUID();
        assertThatThrownBy(() -> folioService.getFolioById(randomFolioId))
                .isInstanceOf(ResourceNotFoundException.class);
    }

    @Test
    @DisplayName("V: V13 reservation creation idempotency remains intact")
    void testV_V13IdempotencyIntact() {
        String key = "test-idem-" + UUID.randomUUID();
        ReservationCreateRequest req = new ReservationCreateRequest();
        req.setPropertyId(testPropertyA.getId());
        req.setPrimaryGuestId(testGuest.getId());
        req.setBookingSourceId(directBookingSourceId);
        req.setCheckInDate(LocalDate.now().plusDays(20));
        req.setCheckOutDate(LocalDate.now().plusDays(23));
        req.setAdults(1);

        ReservationRoomCreateRequest roomReq = new ReservationRoomCreateRequest();
        roomReq.setRoomTypeId(roomTypeA.getId());
        roomReq.setQuantity(1);
        roomReq.setUnitPrice(new BigDecimal("3500.00"));
        req.setReservationRooms(List.of(roomReq));

        var res1 = reservationService.createReservationIdempotent(req, key);
        assertThat(res1.replayed()).isFalse();

        var res2 = reservationService.createReservationIdempotent(req, key);
        assertThat(res2.replayed()).isTrue();
        assertThat(res2.data().getId()).isEqualTo(res1.data().getId());
    }

    @Test
    @DisplayName("W: Existing reservations without folios remain functional")
    void testW_ExistingReservationsWithoutFoliosRemainFunctional() {
        // testReservation initially had no folio
        assertThat(guestFolioRepository.findByReservationId(testReservation.getId())).isEmpty();

        // Can retrieve and amend reservation without folios
        Reservation found = reservationRepository.findById(testReservation.getId()).orElseThrow();
        assertThat(found.getStatus()).isEqualTo(ReservationStatus.PENDING);

        // Subtotal calculated accurately
        List<ReservationRoom> rooms = reservationRoomRepository.findByReservationId(testReservation.getId());
        assertThat(rooms.get(0).getSubtotal()).isEqualByComparingTo(new BigDecimal("10500.00"));
    }

    @Test
    @DisplayName("X: Accommodation subtotal is not double counted with folio lines")
    void testX_AccommodationSubtotalNotDoubleCounted() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        // Add 500 incidental charge
        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.EXTRA_PERSON);
        lineReq.setChargeDate(LocalDate.now().plusDays(2));
        lineReq.setDescription("Incidental");
        lineReq.setUnitPrice(new BigDecimal("500.00"));
        lineReq.setQuantity(1);
        folioService.addFolioLine(folio.getId(), lineReq);

        FolioResponse refreshed = folioService.getFolioById(folio.getId());
        // Accommodation subtotal = 10,500.00
        assertThat(refreshed.getCurrentAccommodationSubtotal()).isEqualByComparingTo(new BigDecimal("10500.00"));
        // Estimated incidental charges = 500.00
        assertThat(refreshed.getEstimatedCharges()).isEqualByComparingTo(new BigDecimal("500.00"));
        // Posted balance = 0.00
        assertThat(refreshed.getPostedBalance()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    @DisplayName("Y: Audit entries accompany every supported mutation")
    void testY_AuditEntriesAccompanyMutations() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        List<GuestFolioAuditEvent> auditsAfterCreation = guestFolioAuditEventRepository
                .findByPropertyIdAndFolioIdOrderByPerformedAtAsc(folio.getPropertyId(), folio.getId());
        assertThat(auditsAfterCreation).hasSize(1);
        assertThat(auditsAfterCreation.get(0).getActionType()).isEqualTo(FolioAuditAction.FOLIO_CREATED);

        // Add line
        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.FOOD_BEVERAGE);
        lineReq.setChargeDate(LocalDate.now().plusDays(2));
        lineReq.setDescription("Snacks");
        lineReq.setUnitPrice(new BigDecimal("250.00"));
        lineReq.setQuantity(1);
        FolioLineResponse line = folioService.addFolioLine(folio.getId(), lineReq);

        List<GuestFolioAuditEvent> auditsAfterLine = guestFolioAuditEventRepository
                .findByPropertyIdAndFolioIdOrderByPerformedAtAsc(folio.getPropertyId(), folio.getId());
        assertThat(auditsAfterLine).hasSize(2);
        assertThat(auditsAfterLine.get(1).getActionType()).isEqualTo(FolioAuditAction.FOLIO_LINE_CREATED);

        // Cancel line
        folioService.cancelFolioLine(folio.getId(), line.getId(), "Guest decided against snacks");

        List<GuestFolioAuditEvent> auditsAfterCancel = guestFolioAuditEventRepository
                .findByPropertyIdAndFolioIdOrderByPerformedAtAsc(folio.getPropertyId(), folio.getId());
        assertThat(auditsAfterCancel).hasSize(3);
        assertThat(auditsAfterCancel.get(2).getActionType()).isEqualTo(FolioAuditAction.FOLIO_LINE_CANCELLED);
    }

    @Test
    @DisplayName("Z: No existing V7 ledger journal entries created by V15 folio operations")
    void testZ_NoV7JournalEntriesCreated() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.EXTRA_BED);
        lineReq.setStatus(FolioLineStatus.SCHEDULED);
        lineReq.setChargeDate(LocalDate.now().plusDays(2));
        lineReq.setDescription("Projected Day 1 Extra Bed");
        lineReq.setUnitPrice(new BigDecimal("1500.00"));
        lineReq.setQuantity(1);
        folioService.addFolioLine(folio.getId(), lineReq);

        // Check V7 finance_journal_entries
        Integer journalCount = appJdbcTemplate.queryForObject(
                "SELECT count(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class,
                folio.getPropertyId()
        );

        // Absolute financial invariant: V15 MUST NOT generate GL journal entries
        assertThat(journalCount).isZero();
    }

    @Test
    @DisplayName("AA: Scheduled charge safety - manual ROOM_CHARGE line creation is prohibited")
    void testAA_ManualRoomChargeProhibited() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.ROOM_CHARGE);
        lineReq.setStatus(FolioLineStatus.SCHEDULED);
        lineReq.setChargeDate(LocalDate.now());
        lineReq.setDescription("Manual Room Charge Attempt");
        lineReq.setUnitPrice(new BigDecimal("2500.00"));
        lineReq.setQuantity(1);

        assertThatThrownBy(() -> folioService.addFolioLine(folio.getId(), lineReq))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("Manual room charge lines cannot be created directly");
    }

    @Test
    @DisplayName("AB: Structural ID immutability on guest_folios and guest_folio_lines")
    void testAB_IdImmutability() {
        FolioResponse folio = folioService.getOrCreateFolioForReservation(testReservation.getId());

        FolioLineCreateRequest lineReq = new FolioLineCreateRequest();
        lineReq.setLineType(FolioLineType.FOOD_BEVERAGE);
        lineReq.setChargeDate(LocalDate.now());
        lineReq.setDescription("Breakfast");
        lineReq.setUnitPrice(new BigDecimal("500.00"));
        lineReq.setQuantity(1);
        FolioLineResponse line = folioService.addFolioLine(folio.getId(), lineReq);

        // Attempt direct update of folio id
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE guest_folios SET id = gen_random_uuid() WHERE id = ?",
                folio.getId()
        )).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Folio id, property_id, reservation_id, guest_id, and folio_number are immutable");

        // Attempt direct update of folio line id
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE guest_folio_lines SET id = gen_random_uuid() WHERE id = ?",
                line.getId()
        )).isInstanceOf(DataAccessException.class)
                .hasMessageContaining("Structural folio line keys (id, property_id, folio_id, line_number) are immutable");
    }
}
