package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.RoomAssignmentCreateRequest;
import com.homestay.pms_backend.dto.request.RoomAssignmentReassignRequest;
import com.homestay.pms_backend.dto.request.RoomStatusUpdateRequest;
import com.homestay.pms_backend.dto.response.RoomAssignmentResponse;
import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Guest;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.entity.RoomAssignmentAuditEvent;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.ReservationRoomStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.IdempotencyInProgressException;
import com.homestay.pms_backend.repository.BookingSourceRepository;
import com.homestay.pms_backend.repository.GuestRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomAssignmentAuditEventRepository;
import com.homestay.pms_backend.repository.RoomAssignmentRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.security.AuthenticatedStaff;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.security.jwt.AccessTokenService;
import com.homestay.pms_backend.service.ReservationService;
import com.homestay.pms_backend.service.RoomAssignmentService;
import com.homestay.pms_backend.service.RoomService;
import com.homestay.pms_backend.test.IsolatedDatabaseTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
@DisplayName("V25 Atomic Physical Room Reassignment Integration Tests")
class RoomAssignmentReassignmentIntegrationTest {

    private static final String TEST_DOMAIN = "@test-v25-reassign.com";
    private static final String VALID_BCRYPT_HASH =
            "$2a$12$e80yq7KjVpEw3W6xK9qXxeQjJcM1q4RkQ9aVbY2vK8n1o2p3q4r5s";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private AccessTokenService accessTokenService;
    @Autowired private PropertyRepository propertyRepository;
    @Autowired private RoomTypeRepository roomTypeRepository;
    @Autowired private RoomRepository roomRepository;
    @Autowired private GuestRepository guestRepository;
    @Autowired private BookingSourceRepository bookingSourceRepository;
    @Autowired private ReservationRepository reservationRepository;
    @Autowired private ReservationRoomRepository reservationRoomRepository;
    @Autowired private RoomAssignmentRepository roomAssignmentRepository;
    @Autowired private RoomAssignmentAuditEventRepository auditEventRepository;
    @Autowired private RoomAssignmentService roomAssignmentService;
    @Autowired private ReservationService reservationService;
    @Autowired private RoomService roomService;
    @Autowired private Environment environment;

    private MockMvc mockMvc;
    private JdbcTemplate adminJdbcTemplate;

    private UUID propertyIdA;
    private UUID propertyIdB;
    private UUID roomTypeA;
    private UUID roomTypeAOther;
    private UUID roomTypeB;
    private UUID roomA101;
    private UUID roomA102;
    private UUID roomA103;
    private UUID roomA104Dirty;
    private UUID roomA105Oos;
    private UUID roomA106Inactive;
    private UUID roomA201OtherType;
    private UUID roomB101;
    private UUID directSourceId;
    private UUID otaSourceId;
    private UUID guestIdA;
    private UUID guestIdB;
    private UUID staffReceptionistId;
    private UUID staffAdminId;
    private String receptionistTokenA;
    private String accountantTokenA;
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
        propertyIdA = createProperty("La Vivante Reassign A", "REASSIGN_A");
        propertyIdB = createProperty("La Vivante Reassign B", "REASSIGN_B");

        roomTypeA = createRoomType(propertyIdA, "Deluxe Room", "DLX_A");
        roomTypeAOther = createRoomType(propertyIdA, "Suite Room", "STE_A");
        roomTypeB = createRoomType(propertyIdB, "Deluxe Room B", "DLX_B");

        roomA101 = createRoom(propertyIdA, roomTypeA, "101", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);
        roomA102 = createRoom(propertyIdA, roomTypeA, "102", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);
        roomA103 = createRoom(propertyIdA, roomTypeA, "103", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);
        roomA104Dirty = createRoom(propertyIdA, roomTypeA, "104", RoomStatus.AVAILABLE, HousekeepingStatus.DIRTY, true);
        roomA105Oos = createRoom(propertyIdA, roomTypeA, "105", RoomStatus.OUT_OF_SERVICE, HousekeepingStatus.CLEAN, true);
        roomA106Inactive = createRoom(propertyIdA, roomTypeA, "106", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, false);
        roomA201OtherType = createRoom(propertyIdA, roomTypeAOther, "201", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);
        roomB101 = createRoom(propertyIdB, roomTypeB, "B101", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);

        directSourceId = ensureBookingSource("DIRECT", "Direct / Walk-in");
        otaSourceId = ensureBookingSource("BOOKING_COM", "Booking.com");

        guestIdA = createGuest(propertyIdA, "Aditi Guest", "aditi" + TEST_DOMAIN);
        guestIdB = createGuest(propertyIdB, "Vikram Guest", "vikram" + TEST_DOMAIN);

        staffAdminId = createStaff("admin" + TEST_DOMAIN, StaffRole.PROPERTY_ADMIN, propertyIdA);
        staffReceptionistId = createStaff("recep" + TEST_DOMAIN, StaffRole.RECEPTIONIST, propertyIdA);
        UUID acctId = createStaff("acct" + TEST_DOMAIN, StaffRole.ACCOUNTANT, propertyIdA);
        UUID viewerId = createStaff("viewer" + TEST_DOMAIN, StaffRole.VIEWER, propertyIdA);

        receptionistTokenA = tokenFor(staffReceptionistId, "recep" + TEST_DOMAIN);
        accountantTokenA = tokenFor(acctId, "acct" + TEST_DOMAIN);
        viewerTokenA = tokenFor(viewerId, "viewer" + TEST_DOMAIN);

        setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    @DisplayName("PENDING and CONFIRMED reassignment succeeds atomically, preserves pricing/dates, and persists immutable audit")
    void pendingAndConfirmedReassignment_succeedsAndAudits() throws Exception {
        // 1. PENDING DIRECT reservation: Room 102 -> Room 103
        ReservationBundle pending = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.PENDING, propertyToday.plusDays(1), propertyToday.plusDays(3), new BigDecimal("3500.00")
        );

        String key1 = "v25-pending-" + UUID.randomUUID();
        mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", pending.assignmentId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", key1)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newRoomId\":\"" + roomA103 + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(header().string("Idempotency-Key", key1))
                .andExpect(jsonPath("$.roomId").value(roomA103.toString()))
                .andExpect(jsonPath("$.status").value("ASSIGNED"))
                .andExpect(jsonPath("$.assignedFrom").value(pending.checkIn().toString()))
                .andExpect(jsonPath("$.assignedUntil").value(pending.checkOut().toString()));

        RoomAssignment oldRow = roomAssignmentRepository.findById(pending.assignmentId()).orElseThrow();
        assertThat(oldRow.getStatus()).isEqualTo(RoomAssignmentStatus.RELEASED);
        assertThat(oldRow.getRoomId()).isEqualTo(roomA102);

        ReservationRoom rrAfter = reservationRoomRepository.findById(pending.reservationRoomId()).orElseThrow();
        assertThat(rrAfter.getQuantity()).isEqualTo(1);
        assertThat(rrAfter.getUnitPrice()).isEqualByComparingTo("3500.00");
        assertThat(rrAfter.getSubtotal()).isEqualByComparingTo("7000.00");

        List<RoomAssignmentAuditEvent> audits = auditEventRepository.findByReservationIdOrderByCreatedAtAsc(pending.reservationId());
        assertThat(audits).hasSize(1);
        RoomAssignmentAuditEvent audit = audits.get(0);
        assertThat(audit.getOldRoomId()).isEqualTo(roomA102);
        assertThat(audit.getNewRoomId()).isEqualTo(roomA103);
        assertThat(audit.getOldAssignmentId()).isEqualTo(pending.assignmentId());
        assertThat(audit.getPerformedByStaffUserId()).isEqualTo(staffReceptionistId);

        // Verify audit immutability trigger rejects UPDATE and DELETE
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "UPDATE room_assignment_audit_events SET new_room_id = ? WHERE id = ?",
                roomA101, audit.getId()))
                .isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "DELETE FROM room_assignment_audit_events WHERE id = ?",
                audit.getId()))
                .isInstanceOf(DataAccessException.class);

        // 2. CONFIRMED reservation -> DIRTY room 104 permitted pre-check-in, but check-in still requires CLEAN
        setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
        ReservationBundle confirmed = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA101,
                ReservationStatus.CONFIRMED, propertyToday, propertyToday.plusDays(2), new BigDecimal("3500.00")
        );
        RoomAssignmentReassignRequest dirtyReq = new RoomAssignmentReassignRequest();
        dirtyReq.setNewRoomId(roomA104Dirty);
        IdempotentResult<RoomAssignmentResponse> dirtyRes = roomAssignmentService.reassignRoomAssignmentIdempotent(
                confirmed.assignmentId(), "v25-dirty-" + UUID.randomUUID(), dirtyReq
        );
        assertThat(dirtyRes.data().getRoomId()).isEqualTo(roomA104Dirty);

        assertThatThrownBy(() -> reservationService.checkInReservation(confirmed.reservationId()))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("housekeeping");
    }

    @Test
    @DisplayName("OTA pre-check-in physical reassignment is allowed without altering booking terms")
    void otaReservationReassignment_allowedPreservingTerms() {
        ReservationBundle ota = createAssignedReservation(
                propertyIdA, guestIdA, otaSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(2), propertyToday.plusDays(4), new BigDecimal("4200.00")
        );

        RoomAssignmentReassignRequest req = new RoomAssignmentReassignRequest();
        req.setNewRoomId(roomA103);
        IdempotentResult<RoomAssignmentResponse> result = roomAssignmentService.reassignRoomAssignmentIdempotent(
                ota.assignmentId(), "v25-ota-" + UUID.randomUUID(), req
        );

        assertThat(result.data().getRoomId()).isEqualTo(roomA103);
        assertThat(result.data().getStatus()).isEqualTo(RoomAssignmentStatus.ASSIGNED);
        Reservation resAfter = reservationRepository.findById(ota.reservationId()).orElseThrow();
        assertThat(resAfter.getBookingSourceId()).isEqualTo(otaSourceId);
        assertThat(resAfter.getCheckInDate()).isEqualTo(ota.checkIn());
        assertThat(resAfter.getCheckOutDate()).isEqualTo(ota.checkOut());
    }

    @Test
    @DisplayName("Invalid reassignment targets and lifecycle states are rejected leaving original assignment ASSIGNED")
    void invalidTargetsAndStates_rejectedLeavingOriginalIntact() {
        ReservationBundle bundle = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(1), propertyToday.plusDays(3), new BigDecimal("3000.00")
        );

        // Same room
        assertRejectedPreservingOriginal(bundle.assignmentId(), roomA102, "different");
        // Different room type
        assertRejectedPreservingOriginal(bundle.assignmentId(), roomA201OtherType, "room type");
        // Inactive room
        assertRejectedPreservingOriginal(bundle.assignmentId(), roomA106Inactive, "inactive");
        // OUT_OF_SERVICE room
        assertRejectedPreservingOriginal(bundle.assignmentId(), roomA105Oos, "out of service");

        // Overlapping assignment on Room 103
        createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA103,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(2), propertyToday.plusDays(4), new BigDecimal("3000.00")
        );
        assertRejectedPreservingOriginal(bundle.assignmentId(), roomA103, "already assigned");

        // Different property (anti-enumeration 404)
        RoomAssignmentReassignRequest crossPropReq = new RoomAssignmentReassignRequest();
        crossPropReq.setNewRoomId(roomB101);
        assertThatThrownBy(() -> roomAssignmentService.reassignRoomAssignmentIdempotent(
                bundle.assignmentId(), "v25-cross-" + UUID.randomUUID(), crossPropReq))
                .hasMessageContaining("Room not found");
        assertThat(roomAssignmentRepository.findById(bundle.assignmentId()).orElseThrow().getStatus())
                .isEqualTo(RoomAssignmentStatus.ASSIGNED);

        // Terminal & CHECKED_IN states (use distinct date windows on roomA101 so V6 doesn't reject setup)
        List<ReservationStatus> blockedStates = List.of(
                ReservationStatus.CHECKED_IN,
                ReservationStatus.CHECKED_OUT,
                ReservationStatus.CANCELLED,
                ReservationStatus.NO_SHOW
        );
        for (int i = 0; i < blockedStates.size(); i++) {
            ReservationStatus st = blockedStates.get(i);
            LocalDate start = propertyToday.plusDays(10L + i * 3L);
            ReservationBundle stateBundle = createAssignedReservation(
                    propertyIdA, guestIdA, directSourceId, roomTypeA, roomA101,
                    st, start, start.plusDays(2), new BigDecimal("3000.00")
            );
            assertRejectedPreservingOriginal(stateBundle.assignmentId(), roomA103, st.name());
        }
    }

    @Test
    @DisplayName("Durable idempotency: same-key replay, payload conflict, and post-TTL audit recovery")
    void durableIdempotency_replayConflictAndPostTtlRecovery() throws Exception {
        ReservationBundle bundle = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(1), propertyToday.plusDays(3), new BigDecimal("3000.00")
        );
        String key = "v25-idem-" + UUID.randomUUID();

        // First call -> 201 Created
        mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", bundle.assignmentId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newRoomId\":\"" + roomA103 + "\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.roomId").value(roomA103.toString()));

        // Same key + same payload -> 200 OK with Idempotent-Replayed: true
        mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", bundle.assignmentId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newRoomId\":\"" + roomA103 + "\"}"))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.roomId").value(roomA103.toString()));

        // Same key + different payload -> 409 Conflict
        setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
        RoomAssignmentReassignRequest diffReq = new RoomAssignmentReassignRequest();
        diffReq.setNewRoomId(roomA101);
        assertThatThrownBy(() -> roomAssignmentService.reassignRoomAssignmentIdempotent(
                bundle.assignmentId(), key, diffReq))
                .isInstanceOf(IdempotencyConflictException.class);

        // Simulate V13 HTTP TTL cleanup -> durable audit table still replays safely!
        adminJdbcTemplate.update("DELETE FROM api_idempotency_keys WHERE idempotency_key = ?", key);
        RoomAssignmentReassignRequest sameReq = new RoomAssignmentReassignRequest();
        sameReq.setNewRoomId(roomA103);
        IdempotentResult<RoomAssignmentResponse> postTtlReplay = roomAssignmentService.reassignRoomAssignmentIdempotent(
                bundle.assignmentId(), key, sameReq
        );
        assertThat(postTtlReplay.replayed()).isTrue();
        assertThat(postTtlReplay.data().getRoomId()).isEqualTo(roomA103);
    }

    @Test
    @DisplayName("6-way identical concurrency, competing target room, opposite-direction locking, and concurrent check-in/cancel/maintenance")
    void concurrencyAndSerialization_preventsDuplicatesDeadlocksAndCoverageLoss() throws Exception {
        // 1. 6-way identical concurrent requests
        ReservationBundle sixWay = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(1), propertyToday.plusDays(3), new BigDecimal("3000.00")
        );
        String sixKey = "v25-sixway-" + UUID.randomUUID();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        CountDownLatch start6 = new CountDownLatch(1);
        List<Future<UUID>> sixFutures = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            sixFutures.add(pool.submit(() -> {
                setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
                try {
                    start6.await();
                    RoomAssignmentReassignRequest r = new RoomAssignmentReassignRequest();
                    r.setNewRoomId(roomA103);
                    return roomAssignmentService.reassignRoomAssignmentIdempotent(
                            sixWay.assignmentId(), sixKey, r
                    ).data().getId();
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
        }
        start6.countDown();
        List<UUID> returnedIds = new ArrayList<>();
        List<Throwable> sixWayErrors = new ArrayList<>();
        for (Future<UUID> f : sixFutures) {
            try {
                returnedIds.add(f.get());
            } catch (java.util.concurrent.ExecutionException ee) {
                sixWayErrors.add(ee.getCause());
            }
        }
        assertThat(returnedIds).isNotEmpty();
        assertThat(returnedIds.stream().distinct().count()).isEqualTo(1);
        for (Throwable err : sixWayErrors) {
            assertThat(err)
                    .as("6-way identical concurrent requests may only fail with retryable IdempotencyInProgressException, never deadlock/timeout")
                    .isInstanceOf(IdempotencyInProgressException.class);
        }
        assertThat(auditEventRepository.findByReservationIdOrderByCreatedAtAsc(sixWay.reservationId())).hasSize(1);

        // 2. Two different reservations concurrently competing for Room 101
        ReservationBundle comp1 = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(4), propertyToday.plusDays(6), new BigDecimal("3000.00")
        );
        ReservationBundle comp2 = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA104Dirty,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(4), propertyToday.plusDays(6), new BigDecimal("3000.00")
        );
        CountDownLatch startComp = new CountDownLatch(1);
        List<Boolean> outcomes = Collections.synchronizedList(new ArrayList<>());
        List<Throwable> compErrors = Collections.synchronizedList(new ArrayList<>());
        Future<?> f1 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startComp.await();
                RoomAssignmentReassignRequest r = new RoomAssignmentReassignRequest();
                r.setNewRoomId(roomA101);
                roomAssignmentService.reassignRoomAssignmentIdempotent(comp1.assignmentId(), "comp1-" + UUID.randomUUID(), r);
                outcomes.add(true);
            } catch (BusinessValidationException bve) {
                outcomes.add(false);
                compErrors.add(bve);
            } finally {
                SecurityContextHolder.clearContext();
            }
            return null;
        });
        Future<?> f2 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startComp.await();
                RoomAssignmentReassignRequest r = new RoomAssignmentReassignRequest();
                r.setNewRoomId(roomA101);
                roomAssignmentService.reassignRoomAssignmentIdempotent(comp2.assignmentId(), "comp2-" + UUID.randomUUID(), r);
                outcomes.add(true);
            } catch (BusinessValidationException bve) {
                outcomes.add(false);
                compErrors.add(bve);
            } finally {
                SecurityContextHolder.clearContext();
            }
            return null;
        });
        startComp.countDown();
        f1.get();
        f2.get();
        assertThat(outcomes.stream().filter(Boolean::booleanValue).count()).isEqualTo(1);
        assertThat(outcomes.stream().filter(b -> !b).count()).isEqualTo(1);
        assertThat(compErrors).hasSize(1);
        assertThat(compErrors.get(0)).isInstanceOf(BusinessValidationException.class);
        assertThat(roomAssignmentRepository.findByReservationRoomId(comp1.reservationRoomId())
                .stream().filter(a -> a.getStatus() == RoomAssignmentStatus.ASSIGNED).count()).isEqualTo(1);
        assertThat(roomAssignmentRepository.findByReservationRoomId(comp2.reservationRoomId())
                .stream().filter(a -> a.getStatus() == RoomAssignmentStatus.ASSIGNED).count()).isEqualTo(1);

        // 3. Opposite-direction concurrent reassignments (102->103 on stay1 and 103->102 on non-overlapping stay2) -> zero deadlocks
        ReservationBundle opp1 = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(10), propertyToday.plusDays(12), new BigDecimal("3000.00")
        );
        ReservationBundle opp2 = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA103,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(15), propertyToday.plusDays(17), new BigDecimal("3000.00")
        );
        CountDownLatch startOpp = new CountDownLatch(1);
        Future<UUID> o1 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startOpp.await();
                RoomAssignmentReassignRequest r = new RoomAssignmentReassignRequest();
                r.setNewRoomId(roomA103);
                return roomAssignmentService.reassignRoomAssignmentIdempotent(opp1.assignmentId(), "opp1-" + UUID.randomUUID(), r).data().getRoomId();
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
        Future<UUID> o2 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startOpp.await();
                RoomAssignmentReassignRequest r = new RoomAssignmentReassignRequest();
                r.setNewRoomId(roomA102);
                return roomAssignmentService.reassignRoomAssignmentIdempotent(opp2.assignmentId(), "opp2-" + UUID.randomUUID(), r).data().getRoomId();
            } finally {
                SecurityContextHolder.clearContext();
            }
        });
        startOpp.countDown();
        assertThat(o1.get()).isEqualTo(roomA103);
        assertThat(o2.get()).isEqualTo(roomA102);

        // 4. Concurrent check-in vs reassignment -> serialized cleanly, never uncovered
        ReservationBundle checkInRace = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday, propertyToday.plusDays(2), new BigDecimal("3000.00")
        );
        CountDownLatch startCheckIn = new CountDownLatch(1);
        Future<?> ci1 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startCheckIn.await();
                reservationService.checkInReservation(checkInRace.reservationId());
            } catch (BusinessValidationException ignored) {
            } finally {
                SecurityContextHolder.clearContext();
            }
            return null;
        });
        Future<?> ci2 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startCheckIn.await();
                RoomAssignmentReassignRequest r = new RoomAssignmentReassignRequest();
                r.setNewRoomId(roomA103);
                roomAssignmentService.reassignRoomAssignmentIdempotent(checkInRace.assignmentId(), "ci-" + UUID.randomUUID(), r);
            } catch (BusinessValidationException ignored) {
            } finally {
                SecurityContextHolder.clearContext();
            }
            return null;
        });
        startCheckIn.countDown();
        ci1.get();
        ci2.get();
        List<RoomAssignment> activeAfterRace = roomAssignmentRepository.findByReservationRoomId(checkInRace.reservationRoomId())
                .stream().filter(a -> a.getStatus() == RoomAssignmentStatus.ASSIGNED).toList();
        assertThat(activeAfterRace).hasSize(1);

        // 5. Concurrent cancellation vs reassignment -> serialized cleanly
        ReservationBundle cancelRace = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA104Dirty,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(20), propertyToday.plusDays(22), new BigDecimal("3000.00")
        );
        CountDownLatch startCancel = new CountDownLatch(1);
        Future<?> ca1 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startCancel.await();
                reservationService.cancelReservation(cancelRace.reservationId());
            } catch (BusinessValidationException ignored) {
            } finally {
                SecurityContextHolder.clearContext();
            }
            return null;
        });
        Future<?> ca2 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startCancel.await();
                RoomAssignmentReassignRequest r = new RoomAssignmentReassignRequest();
                r.setNewRoomId(roomA101);
                roomAssignmentService.reassignRoomAssignmentIdempotent(cancelRace.assignmentId(), "ca-" + UUID.randomUUID(), r);
            } catch (BusinessValidationException ignored) {
            } finally {
                SecurityContextHolder.clearContext();
            }
            return null;
        });
        startCancel.countDown();
        ca1.get();
        ca2.get();
        Reservation resCancelAfter = reservationRepository.findById(cancelRace.reservationId()).orElseThrow();
        if (resCancelAfter.getStatus() == ReservationStatus.CANCELLED) {
            assertThat(roomAssignmentRepository.findByReservationRoomId(cancelRace.reservationRoomId())
                    .stream().noneMatch(a -> a.getStatus() == RoomAssignmentStatus.ASSIGNED)).isTrue();
        }

        // 6. Concurrent room maintenance (OUT_OF_SERVICE) vs reassignment
        ReservationBundle maintRace = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA104Dirty,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(25), propertyToday.plusDays(27), new BigDecimal("3000.00")
        );
        UUID freshRoom = createRoom(propertyIdA, roomTypeA, "109", RoomStatus.AVAILABLE, HousekeepingStatus.CLEAN, true);
        CountDownLatch startMaint = new CountDownLatch(1);
        Future<?> m1 = pool.submit(() -> {
            setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
            try {
                startMaint.await();
                RoomStatusUpdateRequest sReq = new RoomStatusUpdateRequest();
                sReq.setStatus(RoomStatus.OUT_OF_SERVICE);
                roomService.updateRoomStatus(freshRoom, sReq);
            } catch (BusinessValidationException ignored) {
            } finally {
                SecurityContextHolder.clearContext();
            }
            return null;
        });
        Future<?> m2 = pool.submit(() -> {
            setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
            try {
                startMaint.await();
                RoomAssignmentReassignRequest r = new RoomAssignmentReassignRequest();
                r.setNewRoomId(freshRoom);
                roomAssignmentService.reassignRoomAssignmentIdempotent(maintRace.assignmentId(), "m-" + UUID.randomUUID(), r);
            } catch (BusinessValidationException ignored) {
            } finally {
                SecurityContextHolder.clearContext();
            }
            return null;
        });
        startMaint.countDown();
        m1.get();
        m2.get();
        // Either freshRoom is OUT_OF_SERVICE and maintRace kept roomA104Dirty, or maintRace moved to freshRoom
        List<RoomAssignment> maintActive = roomAssignmentRepository.findByReservationRoomId(maintRace.reservationRoomId())
                .stream().filter(a -> a.getStatus() == RoomAssignmentStatus.ASSIGNED).toList();
        assertThat(maintActive).hasSize(1);

        pool.shutdownNow();
    }

    @Test
    @DisplayName("Property-scoped RBAC rejects VIEWER, ACCOUNTANT (403) and unauthenticated (401)")
    void propertyScopedRbac_enforced() throws Exception {
        ReservationBundle bundle = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(1), propertyToday.plusDays(3), new BigDecimal("3000.00")
        );

        // 401 unauthenticated
        SecurityContextHolder.clearContext();
        mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", bundle.assignmentId())
                        .header("Idempotency-Key", "rbac-unauth-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"newRoomId\":\"" + roomA103 + "\"}"))
                .andExpect(status().isUnauthorized());

        // 403 VIEWER and ACCOUNTANT
        for (String token : List.of(viewerTokenA, accountantTokenA)) {
            mockMvc.perform(post("/api/v1/room-assignments/{id}/reassign", bundle.assignmentId())
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                            .header("Idempotency-Key", "rbac-forbid-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"newRoomId\":\"" + roomA103 + "\"}"))
                    .andExpect(status().isForbidden());
        }

        assertThat(roomAssignmentRepository.findById(bundle.assignmentId()).orElseThrow().getStatus())
                .isEqualTo(RoomAssignmentStatus.ASSIGNED);
    }

    @Test
    @DisplayName("Post-flush failure after RELEASED + replacement flush rolls back entire transaction and preserves V6 constraint")
    void postFlushFailure_rollsBackOriginalReleaseReplacementAuditAndIdempotency() {
        ReservationBundle bundle = createAssignedReservation(
                propertyIdA, guestIdA, directSourceId, roomTypeA, roomA102,
                ReservationStatus.CONFIRMED, propertyToday.plusDays(30), propertyToday.plusDays(32), new BigDecimal("3500.00")
        );
        String forcedKey = "FORCE-POST-FLUSH-ROLLBACK";

        adminJdbcTemplate.execute("""
                CREATE OR REPLACE FUNCTION fn_test_force_post_flush_rollback()
                RETURNS TRIGGER AS $$
                BEGIN
                    IF NEW.idempotency_key = 'FORCE-POST-FLUSH-ROLLBACK' THEN
                        RAISE EXCEPTION 'Simulated DB failure after old assignment RELEASED and new assignment flushed';
                    END IF;
                    RETURN NEW;
                END;
                $$ LANGUAGE plpgsql;
                """);
        adminJdbcTemplate.execute("""
                DROP TRIGGER IF EXISTS trg_test_force_post_flush_rollback ON room_assignment_audit_events;
                CREATE TRIGGER trg_test_force_post_flush_rollback
                BEFORE INSERT ON room_assignment_audit_events
                FOR EACH ROW
                EXECUTE FUNCTION fn_test_force_post_flush_rollback();
                """);

        try {
            RoomAssignmentReassignRequest req = new RoomAssignmentReassignRequest();
            req.setNewRoomId(roomA103);

            assertThatThrownBy(() -> roomAssignmentService.reassignRoomAssignmentIdempotent(
                    bundle.assignmentId(), forcedKey, req))
                    .isInstanceOf(DataAccessException.class);

            // 1. Original assignment MUST still be ASSIGNED
            RoomAssignment origAfter = roomAssignmentRepository.findById(bundle.assignmentId()).orElseThrow();
            assertThat(origAfter.getStatus()).isEqualTo(RoomAssignmentStatus.ASSIGNED);
            assertThat(origAfter.getRoomId()).isEqualTo(roomA102);

            // 2. Zero ASSIGNED replacements survive on Room 103 or on the reservationRoom
            List<RoomAssignment> rrAssignments = roomAssignmentRepository.findByReservationRoomId(bundle.reservationRoomId());
            assertThat(rrAssignments).hasSize(1);
            assertThat(roomAssignmentRepository.findByRoomIdAndStatus(roomA103, RoomAssignmentStatus.ASSIGNED)).isEmpty();

            // 3. Zero audit events survive
            assertThat(auditEventRepository.findByReservationIdOrderByCreatedAtAsc(bundle.reservationId())).isEmpty();

            // 4. Zero COMPLETED idempotency keys survive for forcedKey
            Integer completedCount = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM api_idempotency_keys WHERE idempotency_key = ? AND state = 'COMPLETED'",
                    Integer.class,
                    forcedKey
            );
            assertThat(completedCount).isZero();

            // 5. V6 ex_room_assignments_no_overlap constraint remains active
            assertThatThrownBy(() -> adminJdbcTemplate.update(
                    "INSERT INTO room_assignments (id, reservation_room_id, room_id, assigned_from, assigned_until, status, created_at, updated_at) " +
                            "VALUES (?, ?, ?, ?, ?, 'ASSIGNED', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                    UUID.randomUUID(), bundle.reservationRoomId(), roomA102, bundle.checkIn(), bundle.checkOut()))
                    .isInstanceOf(DataAccessException.class)
                    .hasMessageContaining("ex_room_assignments_no_overlap");
        } finally {
            adminJdbcTemplate.execute("DROP TRIGGER IF EXISTS trg_test_force_post_flush_rollback ON room_assignment_audit_events;");
            adminJdbcTemplate.execute("DROP FUNCTION IF EXISTS fn_test_force_post_flush_rollback();");
        }
    }

    private void assertRejectedPreservingOriginal(UUID assignmentId, UUID newRoomId, String expectedSubstring) {
        RoomAssignmentReassignRequest req = new RoomAssignmentReassignRequest();
        req.setNewRoomId(newRoomId);
        assertThatThrownBy(() -> roomAssignmentService.reassignRoomAssignmentIdempotent(
                assignmentId, "v25-rej-" + UUID.randomUUID(), req))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining(expectedSubstring);
        assertThat(roomAssignmentRepository.findById(assignmentId).orElseThrow().getStatus())
                .isEqualTo(RoomAssignmentStatus.ASSIGNED);
    }

    private record ReservationBundle(
            UUID reservationId,
            UUID reservationRoomId,
            UUID assignmentId,
            LocalDate checkIn,
            LocalDate checkOut
    ) {}

    private ReservationBundle createAssignedReservation(
            UUID propertyId,
            UUID guestId,
            UUID bookingSourceId,
            UUID roomTypeId,
            UUID physicalRoomId,
            ReservationStatus status,
            LocalDate checkIn,
            LocalDate checkOut,
            BigDecimal unitPrice
    ) {
        Reservation res = new Reservation();
        res.setPropertyId(propertyId);
        res.setPrimaryGuestId(guestId);
        res.setBookingSourceId(bookingSourceId);
        res.setCheckInDate(checkIn);
        res.setCheckOutDate(checkOut);
        res.setAdults(2);
        res.setChildren(0);
        res.setInfants(0);
        res.setStatus(status);
        Reservation savedRes = reservationRepository.saveAndFlush(res);

        long nights = java.time.temporal.ChronoUnit.DAYS.between(checkIn, checkOut);
        ReservationRoom rr = new ReservationRoom();
        rr.setReservationId(savedRes.getId());
        rr.setRoomTypeId(roomTypeId);
        rr.setQuantity(1);
        rr.setCancelledQuantity(0);
        rr.setUnitPrice(unitPrice);
        rr.setSubtotal(unitPrice.multiply(BigDecimal.valueOf(nights)));
        rr.setStatus(ReservationRoomStatus.CONFIRMED);
        ReservationRoom savedRr = reservationRoomRepository.saveAndFlush(rr);

        RoomAssignment ra = new RoomAssignment();
        ra.setReservationRoomId(savedRr.getId());
        ra.setRoomId(physicalRoomId);
        ra.setAssignedFrom(checkIn);
        ra.setAssignedUntil(checkOut);
        ra.setStatus(RoomAssignmentStatus.ASSIGNED);
        RoomAssignment savedRa = roomAssignmentRepository.saveAndFlush(ra);

        return new ReservationBundle(savedRes.getId(), savedRr.getId(), savedRa.getId(), checkIn, checkOut);
    }

    private UUID createProperty(String name, String code) {
        Property p = new Property();
        p.setName(name);
        p.setCode(code);
        p.setAddressLine1("123 Reassign Road");
        p.setCity("Bengaluru");
        p.setState("Karnataka");
        p.setCountry("India");
        p.setTimezone("Asia/Kolkata");
        p.setActive(true);
        return propertyRepository.saveAndFlush(p).getId();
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

    private UUID createRoom(
            UUID propertyId,
            UUID roomTypeId,
            String roomNumber,
            RoomStatus status,
            HousekeepingStatus hkStatus,
            boolean active
    ) {
        Room r = new Room();
        r.setPropertyId(propertyId);
        r.setRoomTypeId(roomTypeId);
        r.setRoomNumber(roomNumber);
        r.setName("Room " + roomNumber);
        r.setBaseOccupancy(2);
        r.setMaxOccupancy(3);
        r.setStatus(status);
        r.setHousekeepingStatus(hkStatus);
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

    private UUID createGuest(UUID propertyId, String name, String email) {
        Guest g = new Guest();
        g.setName(name);
        g.setEmail(email);
        g.setPhone("9999999999");
        UUID guestId = guestRepository.saveAndFlush(g).getId();
        adminJdbcTemplate.update(
                "INSERT INTO guest_property_associations (guest_id, property_id, first_associated_at, last_activity_at, association_source) VALUES (?, ?, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, 'RESERVATION')",
                guestId, propertyId
        );
        return guestId;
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

    private void setAuthenticatedStaff(UUID staffId, String email) {
        AuthenticatedStaffPrincipal principal = new AuthenticatedStaffPrincipal(
                staffId, email, "Test", "Staff"
        );
        SecurityContext ctx = SecurityContextHolder.createEmptyContext();
        ctx.setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, Collections.emptyList()));
        SecurityContextHolder.setContext(ctx);
    }

    private void cleanupTestData() {
        if (adminJdbcTemplate == null) return;
        adminJdbcTemplate.execute(
                "ALTER TABLE staff_security_audit_events DISABLE TRIGGER USER; " +
                "ALTER TABLE room_assignment_audit_events DISABLE TRIGGER trg_prevent_room_assignment_audit_mutation;"
        );
        try {
            adminJdbcTemplate.execute(
                    "DELETE FROM staff_security_audit_events WHERE email LIKE '%" + TEST_DOMAIN + "'; " +
                    "DELETE FROM room_assignment_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B')); " +
                    "DELETE FROM api_idempotency_keys WHERE property_id IN (SELECT id FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B')); " +
                    "DELETE FROM room_assignments WHERE reservation_room_id IN (SELECT rr.id FROM reservation_rooms rr JOIN reservations r ON rr.reservation_id = r.id WHERE r.property_id IN (SELECT id FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B'))); " +
                    "DELETE FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B'))); " +
                    "DELETE FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B')); " +
                    "DELETE FROM guest_property_associations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B')); " +
                    "DELETE FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B')); " +
                    "DELETE FROM room_types WHERE property_id IN (SELECT id FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B')); " +
                    "DELETE FROM staff_property_roles WHERE staff_user_id IN (SELECT id FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'); " +
                    "DELETE FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'; " +
                    "DELETE FROM properties WHERE code IN ('REASSIGN_A', 'REASSIGN_B'); " +
                    "DELETE FROM guests WHERE email LIKE '%" + TEST_DOMAIN + "';"
            );
        } finally {
            adminJdbcTemplate.execute(
                    "ALTER TABLE staff_security_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE room_assignment_audit_events ENABLE TRIGGER trg_prevent_room_assignment_audit_mutation;"
            );
        }
    }
}
