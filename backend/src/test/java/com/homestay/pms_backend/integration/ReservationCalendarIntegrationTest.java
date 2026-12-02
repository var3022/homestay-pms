package com.homestay.pms_backend.integration;

import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Guest;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.ReservationRoomStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.repository.BookingSourceRepository;
import com.homestay.pms_backend.repository.GuestRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomAssignmentRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.security.AuthenticatedStaff;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.security.jwt.AccessTokenService;
import com.homestay.pms_backend.test.IsolatedDatabaseTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
@DisplayName("Reservation Calendar Integration Tests")
class ReservationCalendarIntegrationTest {

    private static final String TEST_DOMAIN = "@test-calendar.com";
    private static final String VALID_BCRYPT_HASH =
            "$2a$12$e80yq7KjVpEw3W6xK9qXxeQjJcM1q4RkQ9aVbY2vK8n1o2p3q4r5s";

    @Autowired
    private WebApplicationContext webApplicationContext;

    @Autowired
    private AccessTokenService accessTokenService;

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
    private RoomAssignmentRepository roomAssignmentRepository;

    @Autowired
    private Environment environment;

    private MockMvc mockMvc;
    private JdbcTemplate adminJdbcTemplate;

    private UUID propertyIdA;
    private UUID propertyIdB;
    private UUID roomTypeIdA;
    private UUID roomTypeIdB;
    private UUID room101;
    private UUID room102;
    private UUID room103;
    private UUID roomB201;
    private UUID guestId1;
    private UUID guestId2;
    private UUID bookingSourceId;

    private String receptionistTokenA;
    private String viewerTokenA;
    private String accountantTokenA;
    private String superAdminToken;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders
                .webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();

        SecurityContextHolder.clearContext();

        String adminPass = environment.getProperty("TEST_FLYWAY_PASSWORD");
        if (adminPass == null || adminPass.isBlank()) {
            adminPass = environment.getProperty("spring.flyway.password", "disposable_pass");
        }
        String dbUrl = environment.getProperty("auth.datasource.url", "jdbc:postgresql://localhost:5433/v7_disposable_db");

        DriverManagerDataSource adminDs = new DriverManagerDataSource();
        adminDs.setDriverClassName("org.postgresql.Driver");
        adminDs.setUrl(dbUrl);
        adminDs.setUsername("pms_admin");
        adminDs.setPassword(adminPass);
        this.adminJdbcTemplate = new JdbcTemplate(adminDs);

        cleanupTestData();

        propertyIdA = createProperty("La Vivante Calendar A", "CAL_ALPHA", "Asia/Kolkata");
        propertyIdB = createProperty("Other Property B", "CAL_BETA", "Asia/Kolkata");

        roomTypeIdA = createRoomType(propertyIdA, "Deluxe Room", "DLX_CAL");
        roomTypeIdB = createRoomType(propertyIdB, "Standard Room", "STD_CAL");

        room101 = createRoom(propertyIdA, roomTypeIdA, "101", "Garden Suite", "1", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);
        room102 = createRoom(propertyIdA, roomTypeIdA, "102", "Courtyard Room", "1", RoomStatus.OUT_OF_SERVICE, HousekeepingStatus.DIRTY, true);
        room103 = createRoom(propertyIdA, roomTypeIdA, "103", "Verandah Room", "2", RoomStatus.AVAILABLE, HousekeepingStatus.CLEANING_IN_PROGRESS, false);
        roomB201 = createRoom(propertyIdB, roomTypeIdB, "201", "Beta Room", "2", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);

        guestId1 = createGuest("Aarav Mehta", "aarav.secret@example.com", "+919900001111", "PASS-9999");
        guestId2 = createGuest("Priya Nair", "priya.secret@example.com", "+919900002222", "PASS-8888");
        bookingSourceId = createBookingSource("DIRECT_CAL", "Direct Booking");

        receptionistTokenA = createStaffToken("receptionist" + TEST_DOMAIN, StaffRole.RECEPTIONIST, propertyIdA);
        viewerTokenA = createStaffToken("viewer" + TEST_DOMAIN, StaffRole.VIEWER, propertyIdA);
        accountantTokenA = createStaffToken("accountant" + TEST_DOMAIN, StaffRole.ACCOUNTANT, propertyIdA);
        superAdminToken = createStaffToken("superadmin" + TEST_DOMAIN, StaffRole.SUPER_ADMIN, null);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    @DisplayName("Returns assigned blocks, half-open boundaries, same-day turnover, split stay, historical checkout, and zero PII")
    void calendar_projectsRoomsAndAssignedBlocksAccurately() throws Exception {
        // 1. Same-day turnover on room 101:
        //    Booking 1: CHECKED_OUT [May 1, May 4)
        //    Booking 2: CHECKED_IN  [May 4, May 7)
        Reservation r1 = createReservation(propertyIdA, guestId1, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 4), ReservationStatus.CHECKED_OUT);
        ReservationRoom rr1 = createReservationRoom(r1.getId(), roomTypeIdA, 1, 0);
        createAssignment(rr1.getId(), room101, LocalDate.of(2026, 5, 1), LocalDate.of(2026, 5, 4), RoomAssignmentStatus.ASSIGNED);

        // Split stay for r2: room 101 for [May 4, May 6), room 102 for [May 6, May 8)
        Reservation r2 = createReservation(propertyIdA, guestId2, LocalDate.of(2026, 5, 4), LocalDate.of(2026, 5, 8), ReservationStatus.CHECKED_IN);
        ReservationRoom rr2 = createReservationRoom(r2.getId(), roomTypeIdA, 1, 0);
        createAssignment(rr2.getId(), room101, LocalDate.of(2026, 5, 4), LocalDate.of(2026, 5, 6), RoomAssignmentStatus.ASSIGNED);
        createAssignment(rr2.getId(), room102, LocalDate.of(2026, 5, 6), LocalDate.of(2026, 5, 8), RoomAssignmentStatus.ASSIGNED);

        // 2. Boundary non-overlapping assignment on room 101 ending exactly at window start May 1: [Apr 28, May 1) -> excluded
        Reservation rBefore = createReservation(propertyIdA, guestId1, LocalDate.of(2026, 4, 28), LocalDate.of(2026, 5, 1), ReservationStatus.CHECKED_OUT);
        ReservationRoom rrBefore = createReservationRoom(rBefore.getId(), roomTypeIdA, 1, 0);
        createAssignment(rrBefore.getId(), room101, LocalDate.of(2026, 4, 28), LocalDate.of(2026, 5, 1), RoomAssignmentStatus.ASSIGNED);

        // 3. Boundary non-overlapping assignment starting exactly at endDate.plusDays(1) = May 11: [May 11, May 13) -> excluded
        Reservation rAfter = createReservation(propertyIdA, guestId1, LocalDate.of(2026, 5, 11), LocalDate.of(2026, 5, 13), ReservationStatus.CONFIRMED);
        ReservationRoom rrAfter = createReservationRoom(rAfter.getId(), roomTypeIdA, 1, 0);
        createAssignment(rrAfter.getId(), room101, LocalDate.of(2026, 5, 11), LocalDate.of(2026, 5, 13), RoomAssignmentStatus.ASSIGNED);

        // 4. Released assignment and CANCELLED reservation with ASSIGNED row should both be excluded
        Reservation rCancelled = createReservation(propertyIdA, guestId1, LocalDate.of(2026, 5, 2), LocalDate.of(2026, 5, 5), ReservationStatus.CANCELLED);
        ReservationRoom rrCancelled = createReservationRoom(rCancelled.getId(), roomTypeIdA, 1, 1);
        createAssignment(rrCancelled.getId(), room102, LocalDate.of(2026, 5, 2), LocalDate.of(2026, 5, 5), RoomAssignmentStatus.RELEASED);

        Reservation rCancelledWithAssigned = createReservation(propertyIdA, guestId2, LocalDate.of(2026, 5, 3), LocalDate.of(2026, 5, 5), ReservationStatus.CANCELLED);
        ReservationRoom rrCancelledWithAssigned = createReservationRoom(rCancelledWithAssigned.getId(), roomTypeIdA, 1, 0);
        createAssignment(rrCancelledWithAssigned.getId(), room103, LocalDate.of(2026, 5, 3), LocalDate.of(2026, 5, 5), RoomAssignmentStatus.ASSIGNED);

        // 5. Property B room & booking must never appear in Property A's calendar
        Reservation rBeta = createReservation(propertyIdB, guestId1, LocalDate.of(2026, 5, 2), LocalDate.of(2026, 5, 5), ReservationStatus.CONFIRMED);
        ReservationRoom rrBeta = createReservationRoom(rBeta.getId(), roomTypeIdB, 1, 0);
        createAssignment(rrBeta.getId(), roomB201, LocalDate.of(2026, 5, 2), LocalDate.of(2026, 5, 5), RoomAssignmentStatus.ASSIGNED);

        MvcResult result = mockMvc.perform(get("/api/v1/properties/{propertyId}/reservation-calendar", propertyIdA)
                        .param("startDate", "2026-05-01")
                        .param("endDate", "2026-05-10")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.propertyId", is(propertyIdA.toString())))
                .andExpect(jsonPath("$.timezone", is("Asia/Kolkata")))
                .andExpect(jsonPath("$.rooms", hasSize(3)))
                .andExpect(jsonPath("$.rooms[0].roomNumber", is("101")))
                .andExpect(jsonPath("$.rooms[0].assignedBlocks", hasSize(2)))
                .andExpect(jsonPath("$.rooms[0].assignedBlocks[0].reservationStatus", is("CHECKED_OUT")))
                .andExpect(jsonPath("$.rooms[0].assignedBlocks[0].occupyingInventory", is(false)))
                .andExpect(jsonPath("$.rooms[0].assignedBlocks[1].reservationStatus", is("CHECKED_IN")))
                .andExpect(jsonPath("$.rooms[0].assignedBlocks[1].occupyingInventory", is(true)))
                .andExpect(jsonPath("$.rooms[1].roomNumber", is("102")))
                .andExpect(jsonPath("$.rooms[1].status", is("OUT_OF_SERVICE")))
                .andExpect(jsonPath("$.rooms[1].housekeepingStatus", is("DIRTY")))
                .andExpect(jsonPath("$.rooms[1].assignedBlocks", hasSize(1)))
                .andExpect(jsonPath("$.rooms[2].roomNumber", is("103")))
                .andExpect(jsonPath("$.rooms[2].active", is(false)))
                .andExpect(jsonPath("$.rooms[2].assignedBlocks", hasSize(0)))
                .andExpect(jsonPath("$.unassignedBookings", hasSize(0)))
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(body).doesNotContain("aarav.secret@example.com");
        assertThat(body).doesNotContain("+919900001111");
        assertThat(body).doesNotContain("PASS-9999");
        assertThat(body).doesNotContain("Beta Room");
    }

    @Test
    @DisplayName("Computes exact per-night uncovered ranges for multi-room, partial assignment, and partial cancellation")
    void calendar_computesPerNightUncoveredRangesAccurately() throws Exception {
        // Reservation with quantity=3, cancelledQuantity=1 -> activeQuantity=2 for [May 2, May 6)
        // Room 101 assigned for [May 2, May 4) -> May 2-4 has 1 uncovered, May 4-6 has 2 uncovered!
        // Room 102 assigned for [May 3, May 4) -> May 2-3 has 1 uncovered, May 3-4 has 0 uncovered, May 4-6 has 2 uncovered!
        Reservation res = createReservation(propertyIdA, guestId1, LocalDate.of(2026, 5, 2), LocalDate.of(2026, 5, 6), ReservationStatus.CONFIRMED);
        ReservationRoom rr = createReservationRoom(res.getId(), roomTypeIdA, 3, 1);
        createAssignment(rr.getId(), room101, LocalDate.of(2026, 5, 2), LocalDate.of(2026, 5, 4), RoomAssignmentStatus.ASSIGNED);
        createAssignment(rr.getId(), room102, LocalDate.of(2026, 5, 3), LocalDate.of(2026, 5, 4), RoomAssignmentStatus.ASSIGNED);

        // Cancelled reservation with quantity=1, cancelledQuantity=0 must not appear in unassignedBookings
        Reservation cancelledRes = createReservation(propertyIdA, guestId2, LocalDate.of(2026, 5, 2), LocalDate.of(2026, 5, 5), ReservationStatus.CANCELLED);
        createReservationRoom(cancelledRes.getId(), roomTypeIdA, 1, 0);

        mockMvc.perform(get("/api/v1/properties/{propertyId}/reservation-calendar", propertyIdA)
                        .param("startDate", "2026-05-01")
                        .param("endDate", "2026-05-07")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accountantTokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.unassignedBookings", hasSize(1)))
                .andExpect(jsonPath("$.unassignedBookings[0].reservationId", is(res.getId().toString())))
                .andExpect(jsonPath("$.unassignedBookings[0].activeQuantity", is(2)))
                .andExpect(jsonPath("$.unassignedBookings[0].uncoveredRanges", hasSize(2)))
                .andExpect(jsonPath("$.unassignedBookings[0].uncoveredRanges[0].startDate", is("2026-05-02")))
                .andExpect(jsonPath("$.unassignedBookings[0].uncoveredRanges[0].endDateExclusive", is("2026-05-03")))
                .andExpect(jsonPath("$.unassignedBookings[0].uncoveredRanges[0].unassignedQuantity", is(1)))
                .andExpect(jsonPath("$.unassignedBookings[0].uncoveredRanges[1].startDate", is("2026-05-04")))
                .andExpect(jsonPath("$.unassignedBookings[0].uncoveredRanges[1].endDateExclusive", is("2026-05-06")))
                .andExpect(jsonPath("$.unassignedBookings[0].uncoveredRanges[1].unassignedQuantity", is(2)));
    }

    @Test
    @DisplayName("Enforces RBAC (VIEWER denied 403, cross-property denied 404) and date range bounds")
    void calendar_enforcesSecurityAndBounds() throws Exception {
        // VIEWER denied
        mockMvc.perform(get("/api/v1/properties/{propertyId}/reservation-calendar", propertyIdA)
                        .param("startDate", "2026-05-01")
                        .param("endDate", "2026-05-07")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerTokenA))
                .andExpect(status().isForbidden());

        // Cross-property denied (404)
        mockMvc.perform(get("/api/v1/properties/{propertyId}/reservation-calendar", propertyIdB)
                        .param("startDate", "2026-05-01")
                        .param("endDate", "2026-05-07")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isNotFound());

        // SUPER_ADMIN allowed on Property B
        mockMvc.perform(get("/api/v1/properties/{propertyId}/reservation-calendar", propertyIdB)
                        .param("startDate", "2026-05-01")
                        .param("endDate", "2026-05-07")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rooms[*].roomNumber", hasItem("201")));

        // 63 days rejected (400)
        mockMvc.perform(get("/api/v1/properties/{propertyId}/reservation-calendar", propertyIdA)
                        .param("startDate", "2026-05-01")
                        .param("endDate", "2026-07-02")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isBadRequest());

        // 62 days accepted (200)
        mockMvc.perform(get("/api/v1/properties/{propertyId}/reservation-calendar", propertyIdA)
                        .param("startDate", "2026-05-01")
                        .param("endDate", "2026-07-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk());
    }

    private UUID createProperty(String name, String code, String timezone) {
        Property p = new Property();
        p.setName(name);
        p.setCode(code);
        p.setAddressLine1("123 Calendar Road");
        p.setCity("Bengaluru");
        p.setState("Karnataka");
        p.setCountry("India");
        p.setTimezone(timezone);
        p.setActive(true);
        return propertyRepository.save(p).getId();
    }

    private UUID createRoomType(UUID propertyId, String name, String code) {
        RoomType rt = new RoomType();
        rt.setPropertyId(propertyId);
        rt.setName(name);
        rt.setCode(code);
        rt.setCategory(RoomTypeCategory.PRIVATE_ROOM);
        rt.setBaseOccupancy(2);
        rt.setMaxOccupancy(3);
        rt.setMaxExtraBeds(1);
        rt.setActive(true);
        return roomTypeRepository.save(rt).getId();
    }

    private UUID createRoom(
            UUID propertyId,
            UUID roomTypeId,
            String roomNumber,
            String name,
            String floor,
            RoomStatus status,
            HousekeepingStatus housekeepingStatus,
            boolean active
    ) {
        Room r = new Room();
        r.setPropertyId(propertyId);
        r.setRoomTypeId(roomTypeId);
        r.setRoomNumber(roomNumber);
        r.setName(name);
        r.setFloor(floor);
        r.setBaseOccupancy(2);
        r.setMaxOccupancy(3);
        r.setMaxExtraBeds(1);
        r.setBathroomCount(1);
        r.setStatus(status);
        r.setHousekeepingStatus(housekeepingStatus);
        r.setActive(active);
        return roomRepository.save(r).getId();
    }

    private UUID createGuest(String name, String email, String phone, String idNumber) {
        Guest g = new Guest();
        g.setName(name);
        g.setEmail(email);
        g.setPhone(phone);
        g.setIdNumber(idNumber);
        g.setActive(true);
        return guestRepository.save(g).getId();
    }

    private UUID createBookingSource(String code, String name) {
        return bookingSourceRepository.findByCode(code)
                .map(BookingSource::getId)
                .orElseGet(() -> {
                    BookingSource bs = new BookingSource();
                    bs.setCode(code);
                    bs.setName(name);
                    bs.setActive(true);
                    return bookingSourceRepository.save(bs).getId();
                });
    }

    private Reservation createReservation(
            UUID propertyId,
            UUID guestId,
            LocalDate checkIn,
            LocalDate checkOut,
            ReservationStatus status
    ) {
        Reservation r = new Reservation();
        r.setPropertyId(propertyId);
        r.setPrimaryGuestId(guestId);
        r.setBookingSourceId(bookingSourceId);
        r.setCheckInDate(checkIn);
        r.setCheckOutDate(checkOut);
        r.setStatus(status);
        return reservationRepository.save(r);
    }

    private ReservationRoom createReservationRoom(UUID reservationId, UUID roomTypeId, int quantity, int cancelledQuantity) {
        ReservationRoom rr = new ReservationRoom();
        rr.setReservationId(reservationId);
        rr.setRoomTypeId(roomTypeId);
        rr.setQuantity(quantity);
        rr.setCancelledQuantity(cancelledQuantity);
        rr.setUnitPrice(new BigDecimal("2500.00"));
        rr.setSubtotal(new BigDecimal("5000.00"));
        if (cancelledQuantity >= quantity) {
            rr.setStatus(ReservationRoomStatus.CANCELLED);
        } else if (cancelledQuantity > 0) {
            rr.setStatus(ReservationRoomStatus.PARTIALLY_CANCELLED);
        } else {
            rr.setStatus(ReservationRoomStatus.CONFIRMED);
        }
        return reservationRoomRepository.save(rr);
    }

    private void createAssignment(
            UUID reservationRoomId,
            UUID roomId,
            LocalDate assignedFrom,
            LocalDate assignedUntil,
            RoomAssignmentStatus status
    ) {
        RoomAssignment ra = new RoomAssignment();
        ra.setReservationRoomId(reservationRoomId);
        ra.setRoomId(roomId);
        ra.setAssignedFrom(assignedFrom);
        ra.setAssignedUntil(assignedUntil);
        ra.setStatus(status);
        roomAssignmentRepository.save(ra);
    }

    private String createStaffToken(String email, StaffRole role, UUID propertyId) {
        UUID staffId = UUID.randomUUID();
        adminJdbcTemplate.update(
                """
                INSERT INTO staff_users (
                    id, email, password_hash, first_name, last_name, phone,
                    is_active, is_locked, failed_login_attempts, lockout_until,
                    last_login_at, password_changed_at, created_at, updated_at
                ) VALUES (?, ?, ?, 'Test', 'Staff', '+919876543210', true, false, 0, NULL, NULL, CURRENT_TIMESTAMP - INTERVAL '5 seconds', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                staffId,
                email.trim().toLowerCase(),
                VALID_BCRYPT_HASH
        );
        if (role == StaffRole.SUPER_ADMIN) {
            adminJdbcTemplate.update(
                    "INSERT INTO staff_global_roles (staff_user_id, role_code, assigned_at) VALUES (?, ?, CURRENT_TIMESTAMP)",
                    staffId,
                    role.getCode()
            );
        } else if (role != null && propertyId != null) {
            adminJdbcTemplate.update(
                    "INSERT INTO staff_property_roles (staff_user_id, property_id, role_code, assigned_at) VALUES (?, ?, ?, CURRENT_TIMESTAMP)",
                    staffId,
                    propertyId,
                    role.getCode()
            );
        }
        AuthenticatedStaff staff = new AuthenticatedStaff(staffId, email, "Test", "Staff", "+919876543210");
        return accessTokenService.generateAccessToken(staff).token();
    }

    private void cleanupTestData() {
        if (adminJdbcTemplate == null) {
            return;
        }
        adminJdbcTemplate.execute(
                "ALTER TABLE staff_security_audit_events DISABLE TRIGGER trg_staff_security_audit_events_immutable; " +
                "DELETE FROM staff_security_audit_events WHERE email LIKE '%" + TEST_DOMAIN + "'; " +
                "DELETE FROM staff_refresh_tokens WHERE staff_user_id IN (SELECT id FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'); " +
                "DELETE FROM staff_property_roles WHERE staff_user_id IN (SELECT id FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'); " +
                "DELETE FROM staff_global_roles WHERE staff_user_id IN (SELECT id FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'); " +
                "DELETE FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'; " +
                "ALTER TABLE staff_security_audit_events ENABLE TRIGGER trg_staff_security_audit_events_immutable; " +
                "DELETE FROM room_assignments WHERE room_id IN (SELECT id FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('CAL_ALPHA', 'CAL_BETA'))); " +
                "DELETE FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('CAL_ALPHA', 'CAL_BETA'))); " +
                "DELETE FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('CAL_ALPHA', 'CAL_BETA')); " +
                "DELETE FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('CAL_ALPHA', 'CAL_BETA')); " +
                "DELETE FROM room_types WHERE property_id IN (SELECT id FROM properties WHERE code IN ('CAL_ALPHA', 'CAL_BETA')); " +
                "DELETE FROM properties WHERE code IN ('CAL_ALPHA', 'CAL_BETA'); " +
                "DELETE FROM guests WHERE email IN ('aarav.secret@example.com', 'priya.secret@example.com'); " +
                "DELETE FROM booking_sources WHERE code = 'DIRECT_CAL';"
        );
    }
}
