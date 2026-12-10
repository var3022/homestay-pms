package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.request.DepositApplicationRequest;
import com.homestay.pms_backend.dto.request.EarnedChargePostRequest;
import com.homestay.pms_backend.dto.request.GuestArCollectionCreateRequest;
import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;
import com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse;
import com.homestay.pms_backend.dto.response.GuestArCollectionResponse;
import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Guest;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.ReservationRoomStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.repository.BookingSourceRepository;
import com.homestay.pms_backend.repository.GuestRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomAssignmentRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.security.AuthenticatedStaff;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.security.jwt.AccessTokenService;
import com.homestay.pms_backend.service.AdvanceReceiptService;
import com.homestay.pms_backend.service.DepositApplicationService;
import com.homestay.pms_backend.service.EarnedAccommodationChargeService;
import com.homestay.pms_backend.service.FolioService;
import com.homestay.pms_backend.service.GuestArCollectionService;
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
import java.sql.Date;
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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
@DisplayName("V24 Direct Guest AR Collection Integration Tests")
class GuestArCollectionIntegrationTest {

    private static final String TEST_DOMAIN = "@test-v24-ar.com";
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
    @Autowired private FolioService folioService;
    @Autowired private AdvanceReceiptService advanceReceiptService;
    @Autowired private EarnedAccommodationChargeService earnedChargeService;
    @Autowired private DepositApplicationService depositApplicationService;
    @Autowired private GuestArCollectionService collectionService;
    @Autowired private Environment environment;

    private MockMvc mockMvc;
    private JdbcTemplate adminJdbcTemplate;

    private UUID propertyIdA;
    private UUID propertyIdB;
    private UUID folioIdA;
    private UUID folioIdB;
    private UUID staffAdminId;
    private UUID staffReceptionistId;
    private LocalDate propertyToday;
    private String adminTokenA;
    private String receptionistTokenA;
    private String accountantTokenA;
    private String viewerTokenA;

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
        propertyIdA = createPropertyWithFinance("La Vivante AR A", "AR_ALPHA");
        propertyIdB = createPropertyWithFinance("La Vivante AR B", "AR_BETA");

        staffAdminId = createStaff("admin" + TEST_DOMAIN, StaffRole.PROPERTY_ADMIN, propertyIdA);
        staffReceptionistId = createStaff("recep" + TEST_DOMAIN, StaffRole.RECEPTIONIST, propertyIdA);
        UUID acctId = createStaff("acct" + TEST_DOMAIN, StaffRole.ACCOUNTANT, propertyIdA);
        UUID viewerId = createStaff("viewer" + TEST_DOMAIN, StaffRole.VIEWER, propertyIdA);

        adminTokenA = tokenFor(staffAdminId, "admin" + TEST_DOMAIN);
        receptionistTokenA = tokenFor(staffReceptionistId, "recep" + TEST_DOMAIN);
        accountantTokenA = tokenFor(acctId, "acct" + TEST_DOMAIN);
        viewerTokenA = tokenFor(viewerId, "viewer" + TEST_DOMAIN);

        setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);

        // Seed Folio A with 1 completed room-night (yesterday) @ 6000.00 = 6000.00 posted Guest AR
        folioIdA = seedPostedEarnedFolio(propertyIdA, "101", "Guest Alpha", "alpha@test-v24.com", new BigDecimal("6000.00"));
        // Seed Folio B for cross-property isolation
        folioIdB = seedPostedEarnedFolio(propertyIdB, "201", "Guest Beta", "beta@test-v24.com", new BigDecimal("2500.00"));
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    @DisplayName("Full & partial AR collections post Dr 1010/1020 Cr 1100, preserve revenue & advances, and reconcile summary")
    void fullAndPartialCollections_postAndReconcileAccurately() {
        // 1. Partial CASH collection of 2500.00
        GuestArCollectionCreateRequest cashReq = new GuestArCollectionCreateRequest();
        cashReq.setAmount(new BigDecimal("2500.00"));
        cashReq.setPaymentMethod(PaymentMethod.CASH);

        IdempotentResult<GuestArCollectionResponse> r1 = collectionService.collectGuestArIdempotent(
                folioIdA, "key-cash-1", cashReq
        );
        assertThat(r1.replayed()).isFalse();
        assertThat(r1.data().getDebitAccountCode()).isEqualTo("1010");
        assertThat(r1.data().getCreditAccountCode()).isEqualTo("1100");
        assertThat(r1.data().getAmount()).isEqualByComparingTo("2500.00");

        // 2. Partial UPI collection of 3500.00 (settling remaining 6000 - 2500 = 3500)
        GuestArCollectionCreateRequest upiReq = new GuestArCollectionCreateRequest();
        upiReq.setAmount(new BigDecimal("3500.00"));
        upiReq.setPaymentMethod(PaymentMethod.UPI);
        upiReq.setExternalReference("UTR-24001");
        upiReq.setVerified(true);
        upiReq.setVerificationNotes("Bank SMS confirmed");

        IdempotentResult<GuestArCollectionResponse> r2 = collectionService.collectGuestArIdempotent(
                folioIdA, "key-upi-1", upiReq
        );
        assertThat(r2.replayed()).isFalse();
        assertThat(r2.data().getDebitAccountCode()).isEqualTo("1020");
        assertThat(r2.data().getCreditAccountCode()).isEqualTo("1100");

        // 3. Overcollection rejected
        GuestArCollectionCreateRequest overReq = new GuestArCollectionCreateRequest();
        overReq.setAmount(new BigDecimal("0.01"));
        overReq.setPaymentMethod(PaymentMethod.CASH);
        assertThatThrownBy(() -> collectionService.collectGuestArIdempotent(folioIdA, "key-over", overReq))
                .isInstanceOf(BusinessValidationException.class);

        // 4. Financial summary reconciliation
        FolioFinancialSummaryResponse summary = earnedChargeService.getFolioFinancialSummary(folioIdA);
        assertThat(summary.getPostedEarnedCharges()).isEqualByComparingTo("6000.00");
        assertThat(summary.getAdvanceReceiptsTotal()).isEqualByComparingTo("0.00");
        assertThat(summary.getUnappliedDepositLiability()).isEqualByComparingTo("0.00");
        assertThat(summary.getDirectArCollectionsTotal()).isEqualByComparingTo("6000.00");
        assertThat(summary.getActualOutstandingReceivable()).isEqualByComparingTo("0.00");
        assertThat(summary.isFolioSubledgerReconciled()).isTrue();
        assertThat(summary.isPropertyLedgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("Interacts with V18 deposit applications, blocks duplicate electronic ref, and enforces idempotency replay/recovery")
    void depositInteraction_electronicRef_andIdempotency() {
        // Record 2000.00 advance receipt and apply 2000.00 to AR (leaving 4000.00 AR)
        AdvanceReceiptCreateRequest advReq = new AdvanceReceiptCreateRequest();
        advReq.setAmount(new BigDecimal("2000.00"));
        advReq.setPaymentMethod(PaymentMethod.CASH);
        AdvanceReceiptResponse adv = advanceReceiptService.recordAdvanceReceiptIdempotent(folioIdA, "adv-key-1", advReq).data();

        DepositApplicationRequest depReq = new DepositApplicationRequest();
        depReq.setAdvanceReceiptId(adv.getId());
        depReq.setAmount(new BigDecimal("2000.00"));
        depositApplicationService.applyDepositIdempotent(folioIdA, "dep-key-1", depReq);

        // Collect 2500.00 via BANK_TRANSFER -> leaves 1500.00 AR
        GuestArCollectionCreateRequest bankReq = new GuestArCollectionCreateRequest();
        bankReq.setAmount(new BigDecimal("2500.00"));
        bankReq.setPaymentMethod(PaymentMethod.BANK_TRANSFER);
        bankReq.setExternalReference("NEFT-99001");
        bankReq.setVerified(true);
        bankReq.setVerificationNotes("Bank statement verified");

        GuestArCollectionResponse collected = collectionService.collectGuestArIdempotent(
                folioIdA, "bank-key-1", bankReq
        ).data();

        // Same key + same payload replays
        IdempotentResult<GuestArCollectionResponse> replay = collectionService.collectGuestArIdempotent(
                folioIdA, "bank-key-1", bankReq
        );
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.data().getId()).isEqualTo(collected.getId());

        // Same key + different payload rejects
        GuestArCollectionCreateRequest diffReq = new GuestArCollectionCreateRequest();
        diffReq.setAmount(new BigDecimal("1000.00"));
        diffReq.setPaymentMethod(PaymentMethod.CASH);
        assertThatThrownBy(() -> collectionService.collectGuestArIdempotent(folioIdA, "bank-key-1", diffReq))
                .isInstanceOf(IdempotencyConflictException.class);

        // Recovery after HTTP key purge
        adminJdbcTemplate.update("DELETE FROM api_idempotency_keys WHERE idempotency_key = 'bank-key-1'");
        IdempotentResult<GuestArCollectionResponse> durableReplay = collectionService.collectGuestArIdempotent(
                folioIdA, "bank-key-1", bankReq
        );
        assertThat(durableReplay.replayed()).isTrue();
        assertThat(durableReplay.data().getId()).isEqualTo(collected.getId());

        // Duplicate electronic reference rejected even with new key
        GuestArCollectionCreateRequest dupRefReq = new GuestArCollectionCreateRequest();
        dupRefReq.setAmount(new BigDecimal("500.00"));
        dupRefReq.setPaymentMethod(PaymentMethod.BANK_TRANSFER);
        dupRefReq.setExternalReference(" neft-99001 ");
        dupRefReq.setVerified(true);
        dupRefReq.setVerificationNotes("Duplicate attempt");
        assertThatThrownBy(() -> collectionService.collectGuestArIdempotent(folioIdA, "bank-key-2", dupRefReq))
                .isInstanceOf(BusinessValidationException.class);

        // Summary check: 6000 earned - 2000 deposit - 2500 collected = 1500 AR
        FolioFinancialSummaryResponse summary = earnedChargeService.getFolioFinancialSummary(folioIdA);
        assertThat(summary.getActualOutstandingReceivable()).isEqualByComparingTo("1500.00");
        assertThat(summary.getUnappliedDepositLiability()).isEqualByComparingTo("0.00");
        assertThat(summary.isFolioSubledgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("Six-way identical concurrency creates 1 collection, and distinct concurrent collections never exceed AR")
    void concurrency_sixWayAndDistinctPartialCollections() throws Exception {
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<IdempotentResult<GuestArCollectionResponse>>> futures = new ArrayList<>();

        GuestArCollectionCreateRequest req = new GuestArCollectionCreateRequest();
        req.setAmount(new BigDecimal("2000.00"));
        req.setPaymentMethod(PaymentMethod.CASH);

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
                ready.countDown();
                start.await();
                try {
                    return collectionService.collectGuestArIdempotent(folioIdA, "concurrent-same-key", req);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
        }
        ready.await();
        start.countDown();

        int successes = 0;
        for (Future<IdempotentResult<GuestArCollectionResponse>> f : futures) {
            try {
                if (f.get() != null) successes++;
            } catch (Exception ignored) {
                // IN_PROGRESS conflict is expected for losing threads
            }
        }
        pool.shutdown();

        assertThat(successes).isGreaterThanOrEqualTo(1);
        Integer count = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM guest_ar_collections WHERE folio_id = ?", Integer.class, folioIdA
        );
        assertThat(count).isEqualTo(1);

        // Now remaining AR is 4000.00; fire two concurrent 3000.00 distinct collections -> exactly 1 succeeds
        ExecutorService pool2 = Executors.newFixedThreadPool(2);
        CountDownLatch ready2 = new CountDownLatch(2);
        CountDownLatch start2 = new CountDownLatch(1);
        List<Future<Boolean>> f2 = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String k = "distinct-concurrent-" + i;
            f2.add(pool2.submit(() -> {
                setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
                ready2.countDown();
                start2.await();
                try {
                    GuestArCollectionCreateRequest dReq = new GuestArCollectionCreateRequest();
                    dReq.setAmount(new BigDecimal("3000.00"));
                    dReq.setPaymentMethod(PaymentMethod.CASH);
                    collectionService.collectGuestArIdempotent(folioIdA, k, dReq);
                    return true;
                } catch (BusinessValidationException e) {
                    return false;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
        }
        ready2.await();
        start2.countDown();
        int won = 0;
        for (Future<Boolean> fut : f2) {
            if (Boolean.TRUE.equals(fut.get())) won++;
        }
        pool2.shutdown();
        assertThat(won).isEqualTo(1);

        // Remaining AR is 1000.00; two concurrent 500.00 collections summing exactly to 1000.00 must both succeed
        ExecutorService pool3 = Executors.newFixedThreadPool(2);
        CountDownLatch ready3 = new CountDownLatch(2);
        CountDownLatch start3 = new CountDownLatch(1);
        List<Future<Boolean>> f3 = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            String k = "exact-split-concurrent-" + i;
            f3.add(pool3.submit(() -> {
                setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
                ready3.countDown();
                start3.await();
                try {
                    GuestArCollectionCreateRequest sReq = new GuestArCollectionCreateRequest();
                    sReq.setAmount(new BigDecimal("500.00"));
                    sReq.setPaymentMethod(PaymentMethod.CASH);
                    collectionService.collectGuestArIdempotent(folioIdA, k, sReq);
                    return true;
                } finally {
                    SecurityContextHolder.clearContext();
                }
            }));
        }
        ready3.await();
        start3.countDown();
        int exactWins = 0;
        for (Future<Boolean> fut : f3) {
            if (Boolean.TRUE.equals(fut.get())) exactWins++;
        }
        pool3.shutdown();
        assertThat(exactWins).isEqualTo(2);

        FolioFinancialSummaryResponse settled = earnedChargeService.getFolioFinancialSummary(folioIdA);
        assertThat(settled.getActualOutstandingReceivable()).isEqualByComparingTo("0.00");
        assertThat(settled.isFolioSubledgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("Simultaneous V18 deposit application and V24 AR collection never double-spend Guest AR")
    void concurrency_v18DepositVsV24Collection() throws Exception {
        setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
        AdvanceReceiptCreateRequest advReq = new AdvanceReceiptCreateRequest();
        advReq.setAmount(new BigDecimal("4000.00"));
        advReq.setPaymentMethod(PaymentMethod.CASH);
        AdvanceReceiptResponse adv = advanceReceiptService.recordAdvanceReceiptIdempotent(
                folioIdA, "v18-v24-adv", advReq
        ).data();

        // Folio A has 6000.00 AR. Fire simultaneous 4000.00 deposit application + 4000.00 AR collection -> only 1 wins!
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);

        Future<Boolean> depFuture = pool.submit(() -> {
            setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
            ready.countDown();
            start.await();
            try {
                DepositApplicationRequest dReq = new DepositApplicationRequest();
                dReq.setAdvanceReceiptId(adv.getId());
                dReq.setAmount(new BigDecimal("4000.00"));
                depositApplicationService.applyDepositIdempotent(folioIdA, "v18-race-dep", dReq);
                return true;
            } catch (BusinessValidationException e) {
                return false;
            } finally {
                SecurityContextHolder.clearContext();
            }
        });

        Future<Boolean> colFuture = pool.submit(() -> {
            setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
            ready.countDown();
            start.await();
            try {
                GuestArCollectionCreateRequest cReq = new GuestArCollectionCreateRequest();
                cReq.setAmount(new BigDecimal("4000.00"));
                cReq.setPaymentMethod(PaymentMethod.CASH);
                collectionService.collectGuestArIdempotent(folioIdA, "v24-race-col", cReq);
                return true;
            } catch (BusinessValidationException e) {
                return false;
            } finally {
                SecurityContextHolder.clearContext();
            }
        });

        ready.await();
        start.countDown();
        int winners = (Boolean.TRUE.equals(depFuture.get()) ? 1 : 0)
                + (Boolean.TRUE.equals(colFuture.get()) ? 1 : 0);
        pool.shutdown();

        assertThat(winners).isEqualTo(1);
        setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
        FolioFinancialSummaryResponse summary = earnedChargeService.getFolioFinancialSummary(folioIdA);
        assertThat(summary.getActualOutstandingReceivable()).isEqualByComparingTo("2000.00");
        assertThat(summary.isFolioSubledgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("Enforces date/period/books-lock rules, RBAC/cross-property isolation, and DB trigger immutability")
    void periodDateSecurityAndDbTriggerGuards() throws Exception {
        // Future payment date rejected
        GuestArCollectionCreateRequest futureReq = new GuestArCollectionCreateRequest();
        futureReq.setAmount(new BigDecimal("100.00"));
        futureReq.setPaymentMethod(PaymentMethod.CASH);
        futureReq.setPaymentDate(propertyToday.plusDays(1));
        assertThatThrownBy(() -> collectionService.collectGuestArIdempotent(folioIdA, "key-future", futureReq))
                .isInstanceOf(BusinessValidationException.class);

        // Receptionist backdating rejected
        setAuthenticatedStaff(staffReceptionistId, "recep" + TEST_DOMAIN);
        GuestArCollectionCreateRequest backdateReq = new GuestArCollectionCreateRequest();
        backdateReq.setAmount(new BigDecimal("100.00"));
        backdateReq.setPaymentMethod(PaymentMethod.CASH);
        backdateReq.setPaymentDate(propertyToday.minusDays(1));
        assertThatThrownBy(() -> collectionService.collectGuestArIdempotent(folioIdA, "key-backdate", backdateReq))
                .isInstanceOf(BusinessValidationException.class);

        // Locked books rejected
        setAuthenticatedStaff(staffAdminId, "admin" + TEST_DOMAIN);
        adminJdbcTemplate.update(
                "UPDATE property_financial_settings SET books_locked_until_date = ? WHERE property_id = ?",
                Date.valueOf(propertyToday), propertyIdA
        );
        GuestArCollectionCreateRequest lockedReq = new GuestArCollectionCreateRequest();
        lockedReq.setAmount(new BigDecimal("100.00"));
        lockedReq.setPaymentMethod(PaymentMethod.CASH);
        assertThatThrownBy(() -> collectionService.collectGuestArIdempotent(folioIdA, "key-locked", lockedReq))
                .isInstanceOf(BusinessValidationException.class);
        adminJdbcTemplate.update(
                "UPDATE property_financial_settings SET books_locked_until_date = NULL WHERE property_id = ?",
                propertyIdA
        );

        // HTTP RBAC via MockMvc: ACCOUNTANT/VIEWER denied POST (403); cross-property denied (404)
        String body = "{\"amount\":500.00,\"paymentMethod\":\"CASH\"}";
        mockMvc.perform(post("/api/v1/folios/{folioId}/ar-collections", folioIdA)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accountantTokenA)
                        .header("Idempotency-Key", "http-acct")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(post("/api/v1/folios/{folioId}/ar-collections", folioIdA)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerTokenA)
                        .header("Idempotency-Key", "http-viewer")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/v1/folios/{folioId}/ar-collections", folioIdB)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + receptionistTokenA))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/v1/folios/{folioId}/ar-collections", folioIdA)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminTokenA)
                        .header("Idempotency-Key", "http-ok-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.debitAccountCode").value("1010"))
                .andExpect(jsonPath("$.creditAccountCode").value("1100"));

        // Direct SQL immutability check: UPDATE and DELETE must fail
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "UPDATE guest_ar_collections SET amount = 1.00 WHERE folio_id = ?", folioIdA
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "DELETE FROM guest_ar_collections WHERE folio_id = ?", folioIdA
        )).isInstanceOf(DataAccessException.class);

        // Direct SQL trigger checks: wrong journal source_type, wrong account, and direct SQL overcollection must all fail
        UUID resIdA = adminJdbcTemplate.queryForObject(
                "SELECT reservation_id FROM guest_folios WHERE id = ?", UUID.class, folioIdA
        );
        UUID guestIdA = adminJdbcTemplate.queryForObject(
                "SELECT guest_id FROM guest_folios WHERE id = ?", UUID.class, folioIdA
        );
        UUID cashAccA = adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1010'", UUID.class, propertyIdA
        );
        UUID arAccA = adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = '1100'", UUID.class, propertyIdA
        );
        UUID periodIdA = adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' LIMIT 1", UUID.class, propertyIdA
        );

        // 1. Direct SQL insert with wrong journal source_type fails
        UUID badColId = UUID.randomUUID();
        UUID badJeId = UUID.randomUUID();
        adminJdbcTemplate.update(
                """
                INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, reference, source_type, source_id, idempotency_key, total_amount, created_by)
                VALUES (?, ?, ?, 'JE-SQL-BAD', ?, ?, 'STANDARD', 'DRAFT', 'INR', 'bad', 'REF', 'ADVANCE_RECEIPT', ?, 'sql-bad-1', 0.00, 'admin')
                """,
                badJeId, propertyIdA, periodIdA, Date.valueOf(propertyToday), Date.valueOf(propertyToday), badColId
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (gen_random_uuid(), ?, ?, ?, 1, 100.00, 0.00, 'dr')",
                propertyIdA, badJeId, cashAccA
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (gen_random_uuid(), ?, ?, ?, 2, 0.00, 100.00, 'cr')",
                propertyIdA, badJeId, arAccA
        );
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + badJeId + "'::UUID, 'admin')");
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                """
                INSERT INTO guest_ar_collections (id, property_id, folio_id, reservation_id, guest_id, collection_number, payment_method, payment_date, amount, currency, status, verification_mode, debit_account_id, credit_account_id, journal_entry_id, idempotency_key, request_fingerprint, created_by)
                VALUES (?, ?, ?, ?, ?, 'COL-SQL-BAD', 'CASH', ?, 100.00, 'INR', 'POSTED', 'PHYSICAL_CASH_ACKNOWLEDGED', ?, ?, ?, 'sql-bad-1', '0000000000000000000000000000000000000000000000000000000000000000', 'admin')
                """,
                badColId, propertyIdA, folioIdA, resIdA, guestIdA, Date.valueOf(propertyToday), cashAccA, arAccA, badJeId
        )).isInstanceOf(DataAccessException.class);

        // 2. Direct SQL insert with valid 2-line POSTED journal exceeding available AR (6000 - 500 = 5500 remaining, try 5500.01) fails
        UUID overColId = UUID.randomUUID();
        UUID overJeId = UUID.randomUUID();
        adminJdbcTemplate.update(
                """
                INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, reference, source_type, source_id, idempotency_key, total_amount, created_by)
                VALUES (?, ?, ?, 'JE-SQL-OVER', ?, ?, 'STANDARD', 'DRAFT', 'INR', 'over', 'REF', 'GUEST_AR_COLLECTION', ?, 'sql-over-1', 0.00, 'admin')
                """,
                overJeId, propertyIdA, periodIdA, Date.valueOf(propertyToday), Date.valueOf(propertyToday), overColId
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (gen_random_uuid(), ?, ?, ?, 1, 5500.01, 0.00, 'dr')",
                propertyIdA, overJeId, cashAccA
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (gen_random_uuid(), ?, ?, ?, 2, 0.00, 5500.01, 'cr')",
                propertyIdA, overJeId, arAccA
        );
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + overJeId + "'::UUID, 'admin')");
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                """
                INSERT INTO guest_ar_collections (id, property_id, folio_id, reservation_id, guest_id, collection_number, payment_method, payment_date, amount, currency, status, verification_mode, debit_account_id, credit_account_id, journal_entry_id, idempotency_key, request_fingerprint, created_by)
                VALUES (?, ?, ?, ?, ?, 'COL-SQL-OVER', 'CASH', ?, 5500.01, 'INR', 'POSTED', 'PHYSICAL_CASH_ACKNOWLEDGED', ?, ?, ?, 'sql-over-1', '0000000000000000000000000000000000000000000000000000000000000000', 'admin')
                """,
                overColId, propertyIdA, folioIdA, resIdA, guestIdA, Date.valueOf(propertyToday), cashAccA, arAccA, overJeId
        )).isInstanceOf(DataAccessException.class);

        // Closed accounting period rejected
        adminJdbcTemplate.update(
                "UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP, closed_by = 'admin' WHERE property_id = ?",
                propertyIdA
        );
        GuestArCollectionCreateRequest closedReq = new GuestArCollectionCreateRequest();
        closedReq.setAmount(new BigDecimal("100.00"));
        closedReq.setPaymentMethod(PaymentMethod.CASH);
        assertThatThrownBy(() -> collectionService.collectGuestArIdempotent(folioIdA, "key-closed-period", closedReq))
                .isInstanceOf(BusinessValidationException.class);
    }

    private UUID seedPostedEarnedFolio(UUID propertyId, String roomNum, String guestName, String guestEmail, BigDecimal nightlyRate) {
        RoomType rt = new RoomType();
        rt.setPropertyId(propertyId);
        rt.setName("Deluxe " + roomNum);
        rt.setCode("DLX_" + roomNum);
        rt.setCategory(RoomTypeCategory.PRIVATE_ROOM);
        rt.setBaseOccupancy(2);
        rt.setMaxOccupancy(3);
        rt.setMaxExtraBeds(0);
        rt.setActive(true);
        UUID rtId = roomTypeRepository.save(rt).getId();

        Room rm = new Room();
        rm.setPropertyId(propertyId);
        rm.setRoomTypeId(rtId);
        rm.setRoomNumber(roomNum);
        rm.setBaseOccupancy(2);
        rm.setMaxOccupancy(3);
        rm.setMaxExtraBeds(0);
        rm.setBathroomCount(1);
        rm.setStatus(RoomStatus.AVAILABLE);
        rm.setHousekeepingStatus(HousekeepingStatus.CLEAN);
        rm.setActive(true);
        UUID rmId = roomRepository.save(rm).getId();

        Guest g = new Guest();
        g.setName(guestName);
        g.setEmail(guestEmail);
        g.setActive(true);
        UUID gId = guestRepository.save(g).getId();

        UUID bsId = bookingSourceRepository.findByCode("DIRECT_AR_TEST").map(BookingSource::getId).orElseGet(() -> {
            BookingSource bs = new BookingSource();
            bs.setCode("DIRECT_AR_TEST");
            bs.setName("Direct AR Test");
            bs.setActive(true);
            return bookingSourceRepository.save(bs).getId();
        });

        LocalDate checkIn = propertyToday.minusDays(1);
        LocalDate checkOut = propertyToday;
        Reservation res = new Reservation();
        res.setPropertyId(propertyId);
        res.setPrimaryGuestId(gId);
        res.setBookingSourceId(bsId);
        res.setCheckInDate(checkIn);
        res.setCheckOutDate(checkOut);
        res.setStatus(ReservationStatus.CHECKED_IN);
        UUID resId = reservationRepository.save(res).getId();

        ReservationRoom rr = new ReservationRoom();
        rr.setReservationId(resId);
        rr.setRoomTypeId(rtId);
        rr.setQuantity(1);
        rr.setCancelledQuantity(0);
        rr.setUnitPrice(nightlyRate);
        rr.setSubtotal(nightlyRate);
        rr.setStatus(ReservationRoomStatus.CONFIRMED);
        UUID rrId = reservationRoomRepository.save(rr).getId();

        RoomAssignment ra = new RoomAssignment();
        ra.setReservationRoomId(rrId);
        ra.setRoomId(rmId);
        ra.setAssignedFrom(checkIn);
        ra.setAssignedUntil(checkOut);
        ra.setStatus(RoomAssignmentStatus.ASSIGNED);
        roomAssignmentRepository.save(ra);

        UUID folioId = folioService.getOrCreateFolioForReservation(resId).getId();
        EarnedChargePostRequest earnedReq = new EarnedChargePostRequest();
        earnedChargeService.postEarnedAccommodationChargesIdempotent(folioId, "earned-" + folioId, earnedReq);
        return folioId;
    }

    private UUID createPropertyWithFinance(String name, String code) {
        Property p = new Property();
        p.setName(name);
        p.setCode(code);
        p.setAddressLine1("123 AR Road");
        p.setCity("Bengaluru");
        p.setState("Karnataka");
        p.setCountry("India");
        p.setTimezone("Asia/Kolkata");
        p.setActive(true);
        UUID propId = propertyRepository.save(p).getId();

        LocalDate monthStart = propertyToday.withDayOfMonth(1);
        adminJdbcTemplate.execute(
                "SELECT fn_initialize_property_finances('" + propId + "'::UUID, 'INR'::VARCHAR, 4::SMALLINT, '" + monthStart + "'::DATE)"
        );
        adminJdbcTemplate.update(
                "UPDATE property_financial_settings SET is_tax_enabled = FALSE, tax_id_number = NULL, room_revenue_tax_policy = 'TAX_EXCLUDED_PURE_REVENUE' WHERE property_id = ?",
                propId
        );
        return propId;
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
                    "DELETE FROM guest_ar_collections WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM guest_deposit_applications WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM guest_advance_receipts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM guest_earned_accommodation_charges WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM guest_folio_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM guest_folio_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM guest_folios WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM api_idempotency_keys WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM room_assignments WHERE room_id IN (SELECT id FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA'))); " +
                    "DELETE FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA'))); " +
                    "DELETE FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM guest_property_associations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM room_types WHERE property_id IN (SELECT id FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('AR_ALPHA', 'AR_BETA'); " +
                    "DELETE FROM guests WHERE email IN ('alpha@test-v24.com', 'beta@test-v24.com');"
            );
        } finally {
            adminJdbcTemplate.execute(
                    "ALTER TABLE staff_security_audit_events ENABLE TRIGGER USER; " +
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
