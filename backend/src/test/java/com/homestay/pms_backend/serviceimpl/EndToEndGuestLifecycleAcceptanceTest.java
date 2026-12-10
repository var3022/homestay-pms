package com.homestay.pms_backend.serviceimpl;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.entity.RoomAssignmentAuditEvent;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.repository.BookingSourceRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomAssignmentAuditEventRepository;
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
import org.springframework.http.MediaType;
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
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
@DisplayName("Step 17A: Synthetic End-to-End Guest Operational & Financial Lifecycle Acceptance Test")
class EndToEndGuestLifecycleAcceptanceTest {

    private static final String TEST_DOMAIN = "@test-17a-e2e.com";
    private static final String VALID_BCRYPT_HASH =
            "$2a$12$e80yq7KjVpEw3W6xK9qXxeQjJcM1q4RkQ9aVbY2vK8n1o2p3q4r5s";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private AccessTokenService accessTokenService;
    @Autowired private PropertyRepository propertyRepository;
    @Autowired private RoomTypeRepository roomTypeRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private BookingSourceRepository bookingSourceRepository;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private ReservationRoomRepository reservationRoomRepository;
    @Autowired private RoomAssignmentRepository roomAssignmentRepository;
    @Autowired private RoomAssignmentAuditEventRepository auditEventRepository;
    @Autowired private Environment environment;

    private final ObjectMapper objectMapper = new ObjectMapper();
    private MockMvc mockMvc;
    private JdbcTemplate adminJdbcTemplate;

    private UUID propertyIdA;
    private UUID propertyIdB;
    private UUID roomTypeIdA;
    private UUID roomTypeIdB;
    private UUID roomA101;
    private UUID roomB102;
    private UUID roomC103Dirty;
    private UUID roomD104Oos;
    private UUID roomPropB;
    private UUID directSourceId;
    private UUID otaSourceId;
    private String receptionistTokenA;
    private String adminTokenA;
    private String viewerTokenA;
    private LocalDate propertyToday;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();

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

        propertyToday = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        propertyIdA = createPropertyWithFinance("La Vivante Acceptance A", "E2E_17A_A");
        propertyIdB = createPropertyWithFinance("La Vivante Acceptance B", "E2E_17A_B");

        roomTypeIdA = createRoomType(propertyIdA, "Garden Deluxe", "GDX_17A");
        roomTypeIdB = createRoomType(propertyIdB, "Garden Deluxe B", "GDX_17B");

        roomA101 = createRoom(propertyIdA, roomTypeIdA, "101", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);
        roomB102 = createRoom(propertyIdA, roomTypeIdA, "102", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);
        roomC103Dirty = createRoom(propertyIdA, roomTypeIdA, "103", RoomStatus.AVAILABLE, HousekeepingStatus.DIRTY, true);
        roomD104Oos = createRoom(propertyIdA, roomTypeIdA, "104", RoomStatus.OUT_OF_SERVICE, HousekeepingStatus.CLEAN, true);
        roomPropB = createRoom(propertyIdB, roomTypeIdB, "B1", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);

        directSourceId = ensureBookingSource("DIRECT", "Direct / Walk-in");
        otaSourceId = ensureBookingSource("BOOKING_COM", "Booking.com");

        UUID adminId = createStaff("admin" + TEST_DOMAIN, StaffRole.PROPERTY_ADMIN, propertyIdA);
        UUID recepId = createStaff("recep" + TEST_DOMAIN, StaffRole.RECEPTIONIST, propertyIdA);
        UUID viewerId = createStaff("viewer" + TEST_DOMAIN, StaffRole.VIEWER, propertyIdA);

        adminTokenA = tokenFor(adminId, "admin" + TEST_DOMAIN);
        receptionistTokenA = tokenFor(recepId, "recep" + TEST_DOMAIN);
        viewerTokenA = tokenFor(viewerId, "viewer" + TEST_DOMAIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    @DisplayName("Complete Guest Lifecycle: Guest -> Reserve -> Confirm -> Assign A -> V25 Reassign B -> Advance 1000 -> Check-in -> Earned 3000 -> Apply 1000 -> Collect AR 2000 -> Checkout -> Housekeeping Clean -> Replay Idempotency")
    void completeOperationalAndFinancialLifecycle_passesEndToEnd() throws Exception {
        /*
         * Booked vs. Earned Revenue Distinction:
         * - Stay spans 2 booked nights (today - 1 to today + 1) @ ₹3,000.00/night = ₹6,000.00 booked accommodation estimate.
         * - Under V17 date guards, only completed nights (< propertyToday) are eligible for earned revenue recognition,
         *   so 1 completed night (today - 1) posts ₹3,000.00 earned revenue / Guest AR.
         * - Settling ₹1,000.00 advance + ₹2,000.00 direct AR collection brings Guest AR to ₹0.00 for posted earned charges
         *   (a zero Guest AR balance does not prove all originally booked nights were earned); operational checkout remains nonblocking.
         */
        LocalDate checkIn = propertyToday.minusDays(1);
        LocalDate checkOut = propertyToday.plusDays(1);

        // A. Create synthetic guest
        String guestKey = "17a-guest-" + UUID.randomUUID();
        MvcResult guestRes = mockMvc.perform(post("/api/v1/guests")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", guestKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "propertyId": "%s",
                                  "name": "Meera Nair",
                                  "phone": "+919845012345",
                                  "email": "meera.nair%s"
                                }
                                """.formatted(propertyIdA, TEST_DOMAIN)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID guestId = UUID.fromString(readJson(guestRes).get("id").asText());

        // B. Create DIRECT reservation (3 completed nights + 1 future night @ 1000.00/night)
        String resKey = "17a-res-" + UUID.randomUUID();
        String resPayload = """
                {
                  "propertyId": "%s",
                  "primaryGuestId": "%s",
                  "bookingSourceId": "%s",
                  "checkInDate": "%s",
                  "checkOutDate": "%s",
                  "adults": 2,
                  "children": 0,
                  "infants": 0,
                  "reservationRooms": [
                    { "roomTypeId": "%s", "quantity": 1, "unitPrice": 3000.00 }
                  ]
                }
                """.formatted(propertyIdA, guestId, directSourceId, checkIn, checkOut, roomTypeIdA);

        MvcResult resCreate = mockMvc.perform(post("/api/v1/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", resKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(resPayload))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andReturn();
        UUID reservationId = UUID.fromString(readJson(resCreate).get("id").asText());

        // Idempotency replay for reservation creation
        mockMvc.perform(post("/api/v1/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", resKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(resPayload))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(reservationId.toString()));
        assertThat(reservationRepository.findAll().stream().filter(r -> r.getPropertyId().equals(propertyIdA)).count())
                .isEqualTo(1);

        List<ReservationRoom> resRooms = reservationRoomRepository.findByReservationId(reservationId);
        assertThat(resRooms).hasSize(1);
        UUID reservationRoomId = resRooms.get(0).getId();

        // C. Confirm reservation
        mockMvc.perform(patch("/api/v1/reservations/{id}/confirm", reservationId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        // D. Assign physical Room A (101)
        MvcResult assignRes = mockMvc.perform(post("/api/v1/room-assignments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reservationRoomId": "%s",
                                  "roomId": "%s",
                                  "assignedFrom": "%s",
                                  "assignedUntil": "%s"
                                }
                                """.formatted(reservationRoomId, roomA101, checkIn, checkOut)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andReturn();
        UUID assignmentAId = UUID.fromString(readJson(assignRes).get("id").asText());

        // E. Atomically reassign to Room B (102) using V25
        String reassignKey = "17a-reassign-" + UUID.randomUUID();
        MvcResult reassignRes = mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", assignmentAId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", reassignKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newRoomId\":\"" + roomB102 + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roomId").value(roomB102.toString()))
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andReturn();
        UUID assignmentBId = UUID.fromString(readJson(reassignRes).get("id").asText());

        // Replay room reassignment idempotently
        mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", assignmentAId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", reassignKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newRoomId\":\"" + roomB102 + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.id").value(assignmentBId.toString()));

        // F, G, H, I: Verify Room A RELEASED, Room B ASSIGNED, audit event persisted, quantity/dates/price unchanged
        RoomAssignment assignmentA = roomAssignmentRepository.findById(assignmentAId).orElseThrow();
        RoomAssignment assignmentB = roomAssignmentRepository.findById(assignmentBId).orElseThrow();
        assertThat(assignmentA.getStatus()).isEqualTo(RoomAssignmentStatus.RELEASED);
        assertThat(assignmentB.getStatus()).isEqualTo(RoomAssignmentStatus.ASSIGNED);
        List<RoomAssignmentAuditEvent> audits = auditEventRepository.findByReservationIdOrderByCreatedAtAsc(reservationId);
        assertThat(audits).hasSize(1);
        assertThat(audits.get(0).getOldRoomId()).isEqualTo(roomA101);
        assertThat(audits.get(0).getNewRoomId()).isEqualTo(roomB102);

        ReservationRoom rrCheck = reservationRoomRepository.findById(reservationRoomId).orElseThrow();
        assertThat(rrCheck.getQuantity()).isEqualTo(1);
        assertThat(rrCheck.getUnitPrice()).isEqualByComparingTo("3000.00");

        // Open folio & post Advance Receipt ₹1,000 (UPI)
        MvcResult folioRes = mockMvc.perform(post("/api/v1/reservations/{id}/folio", reservationId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk())
                .andReturn();
        UUID folioId = UUID.fromString(readJson(folioRes).get("id").asText());

        String advKey = "17a-adv-" + UUID.randomUUID();
        String advPayload = """
                {
                  "paymentMethod": "UPI",
                  "amount": 1000.00,
                  "externalReference": "UTR-17A-001",
                  "verified": true,
                  "verificationNotes": "GPay verified"
                }
                """;
        MvcResult advRes = mockMvc.perform(post("/api/v1/folios/{folioId}/advance-receipts", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", advKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(advPayload))
                .andExpect(status().isCreated())
                .andReturn();
        UUID advanceReceiptId = UUID.fromString(readJson(advRes).get("id").asText());
        mockMvc.perform(post("/api/v1/folios/{folioId}/advance-receipts", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", advKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(advPayload))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));

        // J & K: Check in using Room B -> verify CHECKED_IN and Room B OCCUPIED
        mockMvc.perform(post("/api/v1/reservations/{id}/check-in", reservationId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CHECKED_IN"));
        assertThat(roomRepository.findById(roomB102).orElseThrow().getStatus()).isEqualTo(RoomStatus.OCCUPIED);
        assertThat(roomRepository.findById(roomA101).orElseThrow().getStatus()).isEqualTo(RoomStatus.AVAILABLE);

        // Post Earned Room Revenue ₹3,000 (3 completed nights < propertyToday @ 1000.00)
        String earnedKey = "17a-earned-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/folios/{folioId}/earned-charges", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", earnedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/folios/{folioId}/earned-charges", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", earnedKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));

        // Apply Deposit ₹1,000
        String depKey = "17a-dep-" + UUID.randomUUID();
        String depPayload = "{\"advanceReceiptId\":\"" + advanceReceiptId + "\",\"amount\":1000.00}";
        mockMvc.perform(post("/api/v1/folios/{folioId}/deposit-applications", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", depKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(depPayload))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/folios/{folioId}/deposit-applications", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", depKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(depPayload))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));

        // Collect Direct Guest AR ₹2,000 (CASH)
        String arKey = "17a-ar-" + UUID.randomUUID();
        String arPayload = "{\"paymentMethod\": \"CASH\", \"amount\": 2000.00}";
        mockMvc.perform(post("/api/v1/folios/{folioId}/ar-collections", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", arKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(arPayload))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/folios/{folioId}/ar-collections", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", arKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(arPayload))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"));

        // Verify Financial Summary & General Ledger Balance
        mockMvc.perform(get("/api/v1/folios/{folioId}/financial-summary", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.postedEarnedCharges").value(3000.00))
                .andExpect(jsonPath("$.advanceReceiptsTotal").value(1000.00))
                .andExpect(jsonPath("$.depositApplicationsTotal").value(1000.00))
                .andExpect(jsonPath("$.directArCollectionsTotal").value(2000.00))
                .andExpect(jsonPath("$.actualOutstandingReceivable").value(0.00))
                .andExpect(jsonPath("$.unappliedDepositLiability").value(0.00))
                .andExpect(jsonPath("$.folioSubledgerReconciled").value(true))
                .andExpect(jsonPath("$.propertyLedgerReconciled").value(true));

        BigDecimal totalDebits = adminJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(debit_amount), 0) FROM finance_journal_lines WHERE property_id = ?",
                BigDecimal.class, propertyIdA);
        BigDecimal totalCredits = adminJdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(credit_amount), 0) FROM finance_journal_lines WHERE property_id = ?",
                BigDecimal.class, propertyIdA);
        assertThat(totalDebits).isEqualByComparingTo("7000.00"); // 1000 + 3000 + 1000 + 2000
        assertThat(totalCredits).isEqualByComparingTo("7000.00");

        // L, M, N: Check out -> assignments released, Room B AVAILABLE + DIRTY
        mockMvc.perform(post("/api/v1/reservations/{id}/check-out", reservationId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CHECKED_OUT"));
        assertThat(roomAssignmentRepository.findById(assignmentBId).orElseThrow().getStatus())
                .isEqualTo(RoomAssignmentStatus.RELEASED);
        Room roomBAfterCheckout = roomRepository.findById(roomB102).orElseThrow();
        assertThat(roomBAfterCheckout.getStatus()).isEqualTo(RoomStatus.AVAILABLE);
        assertThat(roomBAfterCheckout.getHousekeepingStatus()).isEqualTo(HousekeepingStatus.DIRTY);

        // O & P: Housekeeping turnaround DIRTY -> CLEANING_IN_PROGRESS -> CLEAN, then ready for future guest
        mockMvc.perform(patch("/api/v1/rooms/{id}/housekeeping-status", roomB102)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"housekeepingStatus\":\"CLEANING_IN_PROGRESS\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.housekeepingStatus").value("CLEANING_IN_PROGRESS"));
        mockMvc.perform(patch("/api/v1/rooms/{id}/housekeeping-status", roomB102)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"housekeepingStatus\":\"CLEAN\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.housekeepingStatus").value("CLEAN"))
                .andExpect(jsonPath("$.status").value("AVAILABLE"));

        // Future guest can be assigned to cleaned Room B
        MvcResult futureRes = mockMvc.perform(post("/api/v1/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-future-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "propertyId": "%s",
                                  "primaryGuestId": "%s",
                                  "bookingSourceId": "%s",
                                  "checkInDate": "%s",
                                  "checkOutDate": "%s",
                                  "adults": 1,
                                  "children": 0,
                                  "infants": 0,
                                  "reservationRooms": [
                                    { "roomTypeId": "%s", "quantity": 1, "unitPrice": 1500.00 }
                                  ]
                                }
                                """.formatted(propertyIdA, guestId, directSourceId, propertyToday.plusDays(2), propertyToday.plusDays(4), roomTypeIdA)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID futureResId = UUID.fromString(readJson(futureRes).get("id").asText());
        UUID futureRrId = reservationRoomRepository.findByReservationId(futureResId).get(0).getId();
        mockMvc.perform(post("/api/v1/room-assignments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "reservationRoomId": "%s",
                                  "roomId": "%s",
                                  "assignedFrom": "%s",
                                  "assignedUntil": "%s"
                                }
                                """.formatted(futureRrId, roomB102, propertyToday.plusDays(2), propertyToday.plusDays(4))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("ASSIGNED"));
    }

    @Test
    @DisplayName("Failure Paths: overlap, OOS, dirty check-in, double checkout, AR overcollection, dup ref, OTA cancel, RBAC, closed period, cross-property")
    void failurePaths_enforcedAuthoritatively() throws Exception {
        // Seed guest and two reservations
        MvcResult gRes = mockMvc.perform(post("/api/v1/guests")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-fail-g-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"propertyId\":\"%s\",\"name\":\"Fail Guest\",\"phone\":\"+919800000001\",\"email\":\"fail%s\"}".formatted(propertyIdA, TEST_DOMAIN)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID guestId = UUID.fromString(readJson(gRes).get("id").asText());

        LocalDate d1 = propertyToday.plusDays(5);
        LocalDate d2 = propertyToday.plusDays(7);

        UUID res1Id = createConfirmedReservationViaApi(guestId, directSourceId, d1, d2);
        UUID rr1Id = reservationRoomRepository.findByReservationId(res1Id).get(0).getId();

        // Assign Room 101 to res1
        MvcResult a1Res = mockMvc.perform(post("/api/v1/room-assignments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservationRoomId\":\"%s\",\"roomId\":\"%s\",\"assignedFrom\":\"%s\",\"assignedUntil\":\"%s\"}".formatted(rr1Id, roomA101, d1, d2)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID a1Id = UUID.fromString(readJson(a1Res).get("id").asText());

        // 1. Overlapping room assignment rejected (400)
        UUID res2Id = createConfirmedReservationViaApi(guestId, directSourceId, d1, d2);
        UUID rr2Id = reservationRoomRepository.findByReservationId(res2Id).get(0).getId();
        mockMvc.perform(post("/api/v1/room-assignments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservationRoomId\":\"%s\",\"roomId\":\"%s\",\"assignedFrom\":\"%s\",\"assignedUntil\":\"%s\"}".formatted(rr2Id, roomA101, d1, d2)))
                .andExpect(status().isBadRequest());

        // 2. Reassignment to OUT_OF_SERVICE room rejected (400), original intact
        mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", a1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-fail-oos-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newRoomId\":\"" + roomD104Oos + "\"}"))
                .andExpect(status().isBadRequest());
        assertThat(roomAssignmentRepository.findById(a1Id).orElseThrow().getStatus()).isEqualTo(RoomAssignmentStatus.ASSIGNED);

        // 3. Check-in to DIRTY room rejected (400)
        UUID dirtyResId = createConfirmedReservationViaApi(guestId, directSourceId, propertyToday, propertyToday.plusDays(1));
        UUID dirtyRrId = reservationRoomRepository.findByReservationId(dirtyResId).get(0).getId();
        mockMvc.perform(post("/api/v1/room-assignments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservationRoomId\":\"%s\",\"roomId\":\"%s\",\"assignedFrom\":\"%s\",\"assignedUntil\":\"%s\"}".formatted(dirtyRrId, roomC103Dirty, propertyToday, propertyToday.plusDays(1))))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/reservations/{id}/check-in", dirtyResId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isBadRequest());

        // 4. Double checkout rejected (400)
        UUID todayResId = createConfirmedReservationViaApi(guestId, directSourceId, propertyToday.minusDays(1), propertyToday.plusDays(1));
        UUID todayRrId = reservationRoomRepository.findByReservationId(todayResId).get(0).getId();
        mockMvc.perform(post("/api/v1/room-assignments")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"reservationRoomId\":\"%s\",\"roomId\":\"%s\",\"assignedFrom\":\"%s\",\"assignedUntil\":\"%s\"}".formatted(todayRrId, roomB102, propertyToday.minusDays(1), propertyToday.plusDays(1))))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/reservations/{id}/check-in", todayResId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reservations/{id}/check-out", todayResId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk());
        mockMvc.perform(post("/api/v1/reservations/{id}/check-out", todayResId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isBadRequest());

        // 5. Direct AR overcollection & duplicate electronic payment reference (400)
        MvcResult folioRes = mockMvc.perform(post("/api/v1/reservations/{id}/folio", todayResId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk())
                .andReturn();
        UUID folioId = UUID.fromString(readJson(folioRes).get("id").asText());
        // Post earned charge on todayResId (1 completed night = 1000.00) so we can test AR overcollection & duplicate UPI reference
        mockMvc.perform(post("/api/v1/folios/{folioId}/earned-charges", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-fail-earned-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isCreated());

        mockMvc.perform(post("/api/v1/folios/{folioId}/ar-collections", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-over-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\":\"CASH\",\"amount\":1500.00}"))
                .andExpect(status().isBadRequest());

        mockMvc.perform(post("/api/v1/folios/{folioId}/ar-collections", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-dup1-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\":\"UPI\",\"amount\":100.00,\"externalReference\":\"DUP-UTR-17A\",\"verified\":true,\"verificationNotes\":\"ok\"}"))
                .andExpect(status().isCreated());
        mockMvc.perform(post("/api/v1/folios/{folioId}/ar-collections", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-dup2-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\":\"UPI\",\"amount\":100.00,\"externalReference\":\"DUP-UTR-17A\",\"verified\":true,\"verificationNotes\":\"ok\"}"))
                .andExpect(status().isBadRequest());

        // 6. OTA cancellation restriction (400)
        MvcResult otaCreate = mockMvc.perform(post("/api/v1/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-ota-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "propertyId": "%s",
                                  "primaryGuestId": "%s",
                                  "bookingSourceId": "%s",
                                  "externalBookingId": "BDC-17A-001",
                                  "checkInDate": "%s",
                                  "checkOutDate": "%s",
                                  "adults": 1,
                                  "children": 0,
                                  "infants": 0,
                                  "reservationRooms": [
                                    { "roomTypeId": "%s", "quantity": 1, "unitPrice": 1000.00 }
                                  ]
                                }
                                """.formatted(propertyIdA, guestId, otaSourceId, propertyToday.plusDays(10), propertyToday.plusDays(12), roomTypeIdA)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID otaResId = UUID.fromString(readJson(otaCreate).get("id").asText());
        mockMvc.perform(patch("/api/v1/reservations/{id}/cancel", otaResId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isBadRequest());

        // 7. Unauthorized staff action (VIEWER -> 403, unauthenticated -> 401)
        mockMvc.perform(patch("/api/v1/reservations/{id}/cancel", res1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerTokenA))
                .andExpect(status().isForbidden());
        mockMvc.perform(patch("/api/v1/reservations/{id}/cancel", res1Id))
                .andExpect(status().isUnauthorized());

        // 8. Cross-property isolation (404)
        mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", a1Id)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-cross-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newRoomId\":\"" + roomPropB + "\"}"))
                .andExpect(status().isNotFound());

        // 9. Closed accounting period blocks financial posting (400)
        adminJdbcTemplate.update("UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP, closed_by = 'admin' WHERE property_id = ?", propertyIdA);
        mockMvc.perform(post("/api/v1/folios/{folioId}/advance-receipts", folioId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-closed-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"paymentMethod\":\"CASH\",\"amount\":100.00}"))
                .andExpect(status().isBadRequest());
    }

    private UUID createConfirmedReservationViaApi(UUID guestId, UUID sourceId, LocalDate checkIn, LocalDate checkOut) throws Exception {
        MvcResult res = mockMvc.perform(post("/api/v1/reservations")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", "17a-cr-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "propertyId": "%s",
                                  "primaryGuestId": "%s",
                                  "bookingSourceId": "%s",
                                  "checkInDate": "%s",
                                  "checkOutDate": "%s",
                                  "adults": 1,
                                  "children": 0,
                                  "infants": 0,
                                  "reservationRooms": [
                                    { "roomTypeId": "%s", "quantity": 1, "unitPrice": 1000.00 }
                                  ]
                                }
                                """.formatted(propertyIdA, guestId, sourceId, checkIn, checkOut, roomTypeIdA)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID resId = UUID.fromString(readJson(res).get("id").asText());
        mockMvc.perform(patch("/api/v1/reservations/{id}/confirm", resId)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isOk());
        return resId;
    }

    private JsonNode readJson(MvcResult res) throws Exception {
        return objectMapper.readTree(res.getResponse().getContentAsString());
    }

    private UUID createPropertyWithFinance(String name, String code) {
        Property p = new Property();
        p.setName(name);
        p.setCode(code);
        p.setAddressLine1("17A Acceptance Road");
        p.setCity("Bengaluru");
        p.setState("Karnataka");
        p.setCountry("India");
        p.setTimezone("Asia/Kolkata");
        p.setActive(true);
        UUID propId = propertyRepository.saveAndFlush(p).getId();

        LocalDate currentMonthStart = propertyToday.withDayOfMonth(1);
        adminJdbcTemplate.execute(
                "SELECT fn_initialize_property_finances('" + propId + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + currentMonthStart + "'::DATE)"
        );
        adminJdbcTemplate.update(
                "UPDATE property_financial_settings SET is_tax_enabled = FALSE, tax_id_number = NULL, room_revenue_tax_policy = 'TAX_EXCLUDED_PURE_REVENUE' WHERE property_id = ?",
                propId
        );
        return propId;
    }

    private UUID createRoomType(UUID propertyId, String name, String code) {
        RoomType rt = new RoomType();
        rt.setPropertyId(propertyId);
        rt.setName(name);
        rt.setCode(code);
        rt.setCategory(RoomTypeCategory.PRIVATE_ROOM);
        rt.setBaseOccupancy(2);
        rt.setMaxOccupancy(3);
        rt.setActive(true);
        return roomTypeRepository.saveAndFlush(rt).getId();
    }

    private UUID createRoom(UUID propertyId, UUID roomTypeId, String roomNumber, RoomStatus status, HousekeepingStatus hk, boolean active) {
        Room r = new Room();
        r.setPropertyId(propertyId);
        r.setRoomTypeId(roomTypeId);
        r.setRoomNumber(roomNumber);
        r.setName("Room " + roomNumber);
        r.setBaseOccupancy(2);
        r.setMaxOccupancy(3);
        r.setStatus(status);
        r.setHousekeepingStatus(hk);
        r.setActive(active);
        return roomRepository.saveAndFlush(r).getId();
    }

    private UUID ensureBookingSource(String code, String name) {
        return bookingSourceRepository.findByCode(code)
                .map(BookingSource::getId)
                .orElseGet(() -> {
                    BookingSource bs = new BookingSource();
                    bs.setCode(code);
                    bs.setName(name);
                    bs.setActive(true);
                    return bookingSourceRepository.saveAndFlush(bs).getId();
                });
    }

    private UUID createStaff(String email, StaffRole role, UUID propertyId) {
        UUID staffId = UUID.randomUUID();
        adminJdbcTemplate.update(
                """
                INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, is_locked, failed_login_attempts, password_changed_at, created_at, updated_at)
                VALUES (?, ?, ?, 'Test', 'Staff', '+919876543210', true, false, 0, CURRENT_TIMESTAMP - INTERVAL '5 seconds', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """,
                staffId, email.toLowerCase(), VALID_BCRYPT_HASH
        );
        adminJdbcTemplate.update(
                "INSERT INTO staff_property_roles (staff_user_id, property_id, role_code, assigned_at) VALUES (?, ?, ?, CURRENT_TIMESTAMP)",
                staffId, propertyId, role.getCode()
        );
        return staffId;
    }

    private String tokenFor(UUID staffId, String email) {
        return accessTokenService.generateAccessToken(new AuthenticatedStaff(staffId, email, "Test", "Staff", "+919876543210")).token();
    }

    private void cleanupTestData() {
        if (adminJdbcTemplate == null) return;
        adminJdbcTemplate.execute(
                "ALTER TABLE staff_security_audit_events DISABLE TRIGGER USER; " +
                "ALTER TABLE room_assignment_audit_events DISABLE TRIGGER USER; " +
                "ALTER TABLE guest_ar_collections DISABLE TRIGGER USER; " +
                "ALTER TABLE guest_deposit_applications DISABLE TRIGGER USER; " +
                "ALTER TABLE guest_advance_receipts DISABLE TRIGGER USER; " +
                "ALTER TABLE guest_earned_accommodation_charges DISABLE TRIGGER USER; " +
                "ALTER TABLE guest_folio_audit_events DISABLE TRIGGER USER; " +
                "ALTER TABLE guest_folio_lines DISABLE TRIGGER USER; " +
                "ALTER TABLE guest_folios DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_journal_lines DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_journal_entries DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_audit_events DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_accounting_periods DISABLE TRIGGER USER; " +
                "ALTER TABLE property_financial_settings DISABLE TRIGGER USER;"
        );
        try {
            adminJdbcTemplate.execute(
                    "DELETE FROM staff_security_audit_events WHERE email LIKE '%" + TEST_DOMAIN + "'; " +
                    "DELETE FROM staff_property_roles WHERE staff_user_id IN (SELECT id FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'); " +
                    "DELETE FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'; " +
                    "DELETE FROM room_assignment_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM guest_ar_collections WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM guest_deposit_applications WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM guest_advance_receipts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM guest_earned_accommodation_charges WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM guest_folio_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM guest_folio_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM guest_folios WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM api_idempotency_keys WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM room_assignments WHERE room_id IN (SELECT id FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B'))); " +
                    "DELETE FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B'))); " +
                    "DELETE FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM guest_property_associations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM room_types WHERE property_id IN (SELECT id FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B')); " +
                    "DELETE FROM properties WHERE code IN ('E2E_17A_A', 'E2E_17A_B'); " +
                    "DELETE FROM guests WHERE email LIKE '%" + TEST_DOMAIN + "';"
            );
        } finally {
            adminJdbcTemplate.execute(
                    "ALTER TABLE staff_security_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE room_assignment_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE guest_ar_collections ENABLE TRIGGER USER; " +
                    "ALTER TABLE guest_deposit_applications ENABLE TRIGGER USER; " +
                    "ALTER TABLE guest_advance_receipts ENABLE TRIGGER USER; " +
                    "ALTER TABLE guest_earned_accommodation_charges ENABLE TRIGGER USER; " +
                    "ALTER TABLE guest_folio_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE guest_folio_lines ENABLE TRIGGER USER; " +
                    "ALTER TABLE guest_folios ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_journal_lines ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_journal_entries ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_accounting_periods ENABLE TRIGGER USER; " +
                    "ALTER TABLE property_financial_settings ENABLE TRIGGER USER;"
            );
        }
    }
}
