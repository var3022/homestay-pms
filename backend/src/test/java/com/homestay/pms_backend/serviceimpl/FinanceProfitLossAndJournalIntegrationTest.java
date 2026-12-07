package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.request.DepositApplicationRequest;
import com.homestay.pms_backend.dto.request.EarnedChargePostRequest;
import com.homestay.pms_backend.dto.request.FinanceVendorCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetDepreciationCreateRequest;
import com.homestay.pms_backend.dto.request.GuestArCollectionCreateRequest;
import com.homestay.pms_backend.dto.request.OperatingExpenseCreateRequest;
import com.homestay.pms_backend.dto.request.OwnerCapitalContributionRequest;
import com.homestay.pms_backend.dto.request.PropertyAssetPolicyCreateRequest;
import com.homestay.pms_backend.dto.request.PropertyDepreciationPolicyCreateRequest;
import com.homestay.pms_backend.dto.request.PropertyOwnerCreateRequest;
import com.homestay.pms_backend.dto.request.SupplierBillPaymentCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceDashboardResponse;
import com.homestay.pms_backend.dto.response.FinanceJournalEntriesResponse;
import com.homestay.pms_backend.dto.response.FinanceProfitLossResponse;
import com.homestay.pms_backend.dto.response.FixedAssetResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.dto.response.OperatingExpenseResponse;
import com.homestay.pms_backend.entity.BookingSource;
import com.homestay.pms_backend.entity.Guest;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.AssetCapitalizationStatus;
import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.AssetTaxBasisStatus;
import com.homestay.pms_backend.enums.DepreciationPolicyStatus;
import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.FixedAssetAcquisitionMethod;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.IdleAssetDepreciationTreatment;
import com.homestay.pms_backend.enums.OperatingExpenseCategory;
import com.homestay.pms_backend.enums.OwnerContributionMethod;
import com.homestay.pms_backend.enums.PartialMonthConvention;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.ReservationRoomStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.enums.SupplierPaymentMethod;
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
import com.homestay.pms_backend.service.FixedAssetDepreciationService;
import com.homestay.pms_backend.service.FixedAssetService;
import com.homestay.pms_backend.service.FolioService;
import com.homestay.pms_backend.service.GuestArCollectionService;
import com.homestay.pms_backend.service.OperatingExpenseService;
import com.homestay.pms_backend.service.OwnerCapitalService;
import com.homestay.pms_backend.service.SupplierBillPaymentService;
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
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
@DisplayName("Step 3.4.3.13B.20A: Detailed P&L and Journal Drill-Down Integration Tests")
class FinanceProfitLossAndJournalIntegrationTest {

    private static final String TEST_DOMAIN = "@test-20a-fin.com";
    private static final String VALID_BCRYPT_HASH =
            "$2a$12$e80yq7KjVpEw3W6xK9qXxeQjJcM1q4RkQ9aVbY2vK8n1o2p3q4r5s";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private AccessTokenService accessTokenService;
    @Autowired private ObjectMapper objectMapper;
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
    @Autowired private GuestArCollectionService guestArCollectionService;
    @Autowired private OwnerCapitalService ownerCapitalService;
    @Autowired private OperatingExpenseService operatingExpenseService;
    @Autowired private SupplierBillPaymentService supplierBillPaymentService;
    @Autowired private FixedAssetService fixedAssetService;
    @Autowired private FixedAssetDepreciationService fixedAssetDepreciationService;
    @Autowired private Environment environment;

    private MockMvc mockMvc;
    private JdbcTemplate adminJdbcTemplate;

    private Property propAlpha;
    private Property propBeta;
    private UUID superAdminId;
    private UUID propAdminAlphaId;
    private UUID accountantAlphaId;
    private UUID receptionistAlphaId;
    private UUID viewerAlphaId;
    private UUID accountantBetaId;
    private LocalDate propertyToday;

    @BeforeEach
    void setUp() {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();

        String dbUrl = environment.getProperty("spring.datasource.url");
        String adminPass = environment.getProperty("TEST_FLYWAY_PASSWORD");
        if (adminPass == null || adminPass.isBlank()) {
            adminPass = environment.getProperty("spring.flyway.password", "disposable_pass");
        }
        DriverManagerDataSource adminDs = new DriverManagerDataSource();
        adminDs.setDriverClassName("org.postgresql.Driver");
        adminDs.setUrl(dbUrl);
        adminDs.setUsername("pms_admin");
        adminDs.setPassword(adminPass);
        adminJdbcTemplate = new JdbcTemplate(adminDs);

        cleanupTestData();

        propertyToday = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        propAlpha = createProperty("PL_ALPHA", "La Vivante P&L Test");
        propBeta = createProperty("PL_BETA", "Other Property P&L Test");

        LocalDate cutoverStart = propertyToday.minusMonths(3).withDayOfMonth(1);
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propAlpha.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propBeta.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");
        adminJdbcTemplate.update(
                "UPDATE property_financial_settings SET is_tax_enabled = FALSE, tax_id_number = NULL, room_revenue_tax_policy = 'TAX_EXCLUDED_PURE_REVENUE', expense_tax_policy = 'GROSS_EXPENSE_ONLY' WHERE property_id IN (?, ?)",
                propAlpha.getId(), propBeta.getId()
        );

        ensureAccountingPeriodsCover(propAlpha.getId(), cutoverStart, propertyToday.plusMonths(1));
        ensureAccountingPeriodsCover(propBeta.getId(), cutoverStart, propertyToday.plusMonths(1));

        superAdminId = createGlobalSuperAdmin("superadmin" + TEST_DOMAIN);
        propAdminAlphaId = createPropertyStaff("propadmin" + TEST_DOMAIN, propAlpha.getId(), StaffRole.PROPERTY_ADMIN);
        accountantAlphaId = createPropertyStaff("accountant" + TEST_DOMAIN, propAlpha.getId(), StaffRole.ACCOUNTANT);
        receptionistAlphaId = createPropertyStaff("recep" + TEST_DOMAIN, propAlpha.getId(), StaffRole.RECEPTIONIST);
        viewerAlphaId = createPropertyStaff("viewer" + TEST_DOMAIN, propAlpha.getId(), StaffRole.VIEWER);
        accountantBetaId = createPropertyStaff("accountant.beta" + TEST_DOMAIN, propBeta.getId(), StaffRole.ACCOUNTANT);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    void zeroActivityAndAuthorizationMatrixAndValidation() throws Exception {
        LocalDate from = propertyToday.withDayOfMonth(1);
        LocalDate to = propertyToday;

        // Zero-activity P&L returns 200 with zero totals
        FinanceProfitLossResponse zeroPl = fetchProfitLoss(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to
        );
        assertThat(zeroPl.getMetadata().getPropertyId()).isEqualTo(propAlpha.getId());
        assertThat(zeroPl.getMetadata().getCurrency()).isEqualTo("INR");
        assertThat(zeroPl.getMetadata().getPropertyTimezone()).isEqualTo("Asia/Kolkata");
        assertThat(zeroPl.getTotalRevenue()).isEqualByComparingTo("0.00");
        assertThat(zeroPl.getOperatingExpensesExcludingDepreciation()).isEqualByComparingTo("0.00");
        assertThat(zeroPl.getDepreciationExpense()).isEqualByComparingTo("0.00");
        assertThat(zeroPl.getTotalExpenses()).isEqualByComparingTo("0.00");
        assertThat(zeroPl.getOperatingResultBeforeDepreciation()).isEqualByComparingTo("0.00");
        assertThat(zeroPl.getNetAccountingProfit()).isEqualByComparingTo("0.00");

        FinanceJournalEntriesResponse zeroJournals = fetchJournalEntries(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, null, 0, 25
        );
        assertThat(zeroJournals.getTotalElements()).isZero();
        assertThat(zeroJournals.getTotalPages()).isZero();
        assertThat(zeroJournals.isHasNext()).isFalse();
        assertThat(zeroJournals.isHasPrevious()).isFalse();
        assertThat(zeroJournals.getEntries()).isEmpty();

        // Authorization matrix for both endpoints
        String plUrl = "/api/v1/properties/" + propAlpha.getId() + "/finance/profit-loss?from=" + from + "&to=" + to;
        String jeUrl = "/api/v1/properties/" + propAlpha.getId() + "/finance/journal-entries?from=" + from + "&to=" + to;

        for (String url : List.of(plUrl, jeUrl)) {
            mockMvc.perform(get(url)).andExpect(status().isUnauthorized());

            mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(superAdminId, "superadmin" + TEST_DOMAIN)))
                    .andExpect(status().isOk());
            mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN)))
                    .andExpect(status().isOk());
            mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN)))
                    .andExpect(status().isOk());

            mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(receptionistAlphaId, "recep" + TEST_DOMAIN)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(viewerAlphaId, "viewer" + TEST_DOMAIN)))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantBetaId, "accountant.beta" + TEST_DOMAIN)))
                    .andExpect(status().isNotFound());
        }

        // Validation errors (400)
        String token = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/profit-loss")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/profit-loss?from=2026-12-10&to=2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/profit-loss?from=2020-01-01&to=2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/profit-loss?from=bad-date&to=2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/journal-entries?from=" + from + "&to=" + to + "&page=-1")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/journal-entries?from=" + from + "&to=" + to + "&size=0")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/journal-entries?from=" + from + "&to=" + to + "&size=101")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void fullAccountingClassificationReconciliationAndExclusions() throws Exception {
        setAuthenticatedStaff(propAdminAlphaId, "propadmin" + TEST_DOMAIN);

        // 1. Owner capital ₹50,000 (excluded from revenue)
        PropertyOwnerCreateRequest ownerReq = new PropertyOwnerCreateRequest();
        ownerReq.setOwnerName("Owner Alpha");
        ownerReq.setContactEmail("owner@test-20a.com");
        ownerReq.setContactPhone("+919800000010");
        UUID ownerId = ownerCapitalService.registerOwner(propAlpha.getId(), ownerReq).getId();

        OwnerCapitalContributionRequest capReq = new OwnerCapitalContributionRequest();
        capReq.setOwnerId(ownerId);
        capReq.setContributionMethod(OwnerContributionMethod.BANK_CONTRIBUTION);
        capReq.setAmount(new BigDecimal("50000.00"));
        capReq.setCurrency("INR");
        capReq.setTransactionDate(propertyToday);
        capReq.setAccountingDate(propertyToday);
        capReq.setExternalReference("NEFT-20A-CAP");
        capReq.setBankCreditVerified(true);
        capReq.setVerificationNotes("Capital");
        ownerCapitalService.recordContributionIdempotent(propAlpha.getId(), "cap-20a-" + UUID.randomUUID(), capReq);

        // 2. Folio: ₹1,000 Advance (excluded), ₹3,500 Room Charge, ₹1,000 Deposit App, ₹2,500 AR Collection (excluded)
        RoomType rt = createRoomType(propAlpha.getId(), "DLX20A", "Deluxe", new BigDecimal("3500.00"));
        Room room = createRoom(propAlpha.getId(), rt.getId(), "201");
        Guest guest = createGuest("guest20a@test-20a.com", "Guest 20A");
        BookingSource source = bookingSourceRepository.findAll().get(0);
        Reservation res = createCheckedInReservation(
                propAlpha.getId(), guest.getId(), source.getId(), rt.getId(), room.getId(),
                propertyToday.minusDays(1), propertyToday.plusDays(1), new BigDecimal("3500.00")
        );
        FolioResponse folio = folioService.getOrCreateFolioForReservation(res.getId());

        AdvanceReceiptCreateRequest advReq = new AdvanceReceiptCreateRequest();
        advReq.setAmount(new BigDecimal("1000.00"));
        advReq.setPaymentMethod(PaymentMethod.UPI);
        advReq.setPaymentDate(propertyToday);
        advReq.setExternalReference("UPI-20A-ADV");
        advReq.setVerified(true);
        advReq.setVerificationNotes("Advance");
        UUID advId = advanceReceiptService.recordAdvanceReceiptIdempotent(folio.getId(), "adv-20a-" + UUID.randomUUID(), advReq).data().getId();

        EarnedChargePostRequest chargeReq = new EarnedChargePostRequest();
        chargeReq.setServiceDate(propertyToday.minusDays(1));
        earnedChargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), "chg-20a-" + UUID.randomUUID(), chargeReq);

        DepositApplicationRequest appReq = new DepositApplicationRequest();
        appReq.setAdvanceReceiptId(advId);
        appReq.setAmount(new BigDecimal("1000.00"));
        depositApplicationService.applyDepositIdempotent(folio.getId(), "app-20a-" + UUID.randomUUID(), appReq);

        GuestArCollectionCreateRequest arReq = new GuestArCollectionCreateRequest();
        arReq.setAmount(new BigDecimal("2500.00"));
        arReq.setPaymentMethod(PaymentMethod.CASH);
        arReq.setPaymentDate(propertyToday);
        arReq.setVerified(true);
        arReq.setVerificationNotes("AR Cash");
        guestArCollectionService.collectGuestArIdempotent(folio.getId(), "ar-20a-" + UUID.randomUUID(), arReq);

        // 3. Operating Expense (VENDOR_BILL_UNPAID ₹1,234.56) + Supplier Bill Settlement (must NOT double expense)
        FinanceVendorCreateRequest vendorReq = new FinanceVendorCreateRequest();
        vendorReq.setVendorName("Vendor 20A");
        vendorReq.setContactEmail("vendor@test-20a.com");
        vendorReq.setContactPhone("+919800000020");
        UUID vendorId = operatingExpenseService.registerVendor(propAlpha.getId(), vendorReq).getId();

        OperatingExpenseCreateRequest expReq = new OperatingExpenseCreateRequest();
        expReq.setVendorId(vendorId);
        expReq.setExpenseCategory(OperatingExpenseCategory.UTILITIES);
        expReq.setPaymentType(ExpensePaymentType.VENDOR_BILL_UNPAID);
        expReq.setDescription("Electricity bill");
        expReq.setVendorInvoiceNumber("INV-20A-1");
        expReq.setEvidenceReference("EV-20A-1");
        expReq.setExpenseDate(propertyToday);
        expReq.setAccountingDate(propertyToday);
        expReq.setAmount(new BigDecimal("1234.56"));
        expReq.setCurrency("INR");
        expReq.setNonCapitalExpenseConfirmed(true);
        expReq.setClassificationRationale("Utility expense");
        OperatingExpenseResponse exp = operatingExpenseService
                .recordExpenseIdempotent(propAlpha.getId(), "exp-20a-" + UUID.randomUUID(), expReq).data();

        SupplierBillPaymentCreateRequest payReq = new SupplierBillPaymentCreateRequest();
        payReq.setPaymentMethod(SupplierPaymentMethod.BANK_PAYMENT);
        payReq.setAmount(new BigDecimal("1234.56"));
        payReq.setCurrency("INR");
        payReq.setPaymentDate(propertyToday);
        payReq.setAccountingDate(propertyToday);
        payReq.setExternalReference("NEFT-BILL-20A");
        payReq.setBankDebitVerified(true);
        payReq.setVerificationNotes("Paid bill");
        supplierBillPaymentService.recordPaymentIdempotent(
                propAlpha.getId(), exp.getId(), "billpay-20a-" + UUID.randomUUID(), payReq
        );

        // 4. Fixed asset ₹20,000 (excluded from expenses) + Depreciation ₹500 (separate)
        LocalDate prev1st = propertyToday.minusMonths(1).withDayOfMonth(1);
        PropertyAssetPolicyCreateRequest apol = new PropertyAssetPolicyCreateRequest();
        apol.setCapitalizationStatus(AssetCapitalizationStatus.APPROVED);
        apol.setTaxBasisStatus(AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED);
        apol.setCapitalizationThresholdAmount(new BigDecimal("5000.00"));
        apol.setCapitalizationRuleSummary("Cap >= 5000");
        apol.setRepairsVsCapitalPolicy("Repairs");
        apol.setInServiceDatePolicy("In service");
        apol.setSalvageValuePolicy("Zero");
        apol.setDefaultDepreciationMethod(AssetDepreciationMethod.STRAIGHT_LINE);
        apol.setCategoryUsefulLivesMonths(Map.of(
                FixedAssetCategory.AIR_CONDITIONERS, 40,
                FixedAssetCategory.FURNITURE_AND_FIXTURES, 40,
                FixedAssetCategory.BEDS_AND_MATTRESSES, 40,
                FixedAssetCategory.WASHING_MACHINES, 40,
                FixedAssetCategory.REFRIGERATORS, 40,
                FixedAssetCategory.KITCHEN_EQUIPMENT, 40,
                FixedAssetCategory.COMPUTERS_AND_IT, 40,
                FixedAssetCategory.OTHER_EQUIPMENT, 40
        ));
        apol.setSupportingPolicyReference("POL-20A");
        apol.setEffectiveDate(prev1st);
        fixedAssetService.approveAssetPolicyIdempotent(propAlpha.getId(), "apol-20a-" + UUID.randomUUID(), apol);

        FixedAssetCreateRequest assetReq = new FixedAssetCreateRequest();
        assetReq.setAssetName("AC 20A");
        assetReq.setAssetCategory(FixedAssetCategory.AIR_CONDITIONERS);
        assetReq.setDescription("AC");
        assetReq.setAcquisitionMethod(FixedAssetAcquisitionMethod.BANK_PURCHASE);
        assetReq.setAcquisitionDate(prev1st);
        assetReq.setInServiceDate(prev1st);
        assetReq.setAccountingDate(propertyToday);
        assetReq.setAcquisitionCost(new BigDecimal("20000.00"));
        assetReq.setSalvageValue(BigDecimal.ZERO);
        assetReq.setUsefulLifeMonths(40);
        assetReq.setDepreciationMethod(AssetDepreciationMethod.STRAIGHT_LINE);
        assetReq.setCurrency("INR");
        assetReq.setExternalReference("NEFT-AC-20A");
        assetReq.setEvidenceReference("INV-AC-20A");
        assetReq.setBankDebitVerified(true);
        assetReq.setVerificationNotes("Verified");
        FixedAssetResponse asset = fixedAssetService
                .registerFixedAssetIdempotent(propAlpha.getId(), "asset-20a-" + UUID.randomUUID(), assetReq).data();

        PropertyDepreciationPolicyCreateRequest dpol = new PropertyDepreciationPolicyCreateRequest();
        dpol.setStatus(DepreciationPolicyStatus.APPROVED);
        dpol.setPartialMonthConvention(PartialMonthConvention.FULL_MONTH_IN_SERVICE);
        dpol.setIdleAssetTreatment(IdleAssetDepreciationTreatment.CONTINUE_DEPRECIATION);
        dpol.setEffectiveDate(prev1st);
        dpol.setSupportingPolicyReference("DPOL-20A");
        dpol.setApprovalRationale("SLM");
        fixedAssetDepreciationService.approveDepreciationPolicyIdempotent(propAlpha.getId(), "dpol-20a-" + UUID.randomUUID(), dpol);

        FixedAssetDepreciationCreateRequest deprReq = new FixedAssetDepreciationCreateRequest();
        deprReq.setDepreciationMonth(prev1st);
        deprReq.setAccountingDate(propertyToday);
        fixedAssetDepreciationService.postMonthlyDepreciationIdempotent(
                propAlpha.getId(), asset.getId(), "depr-20a-" + UUID.randomUUID(), deprReq
        );

        // 5. Add other revenue (4190: ₹500.00), contra revenue (4990: ₹200.00), inactive historical revenue (4195: ₹150.00),
        //    and a DRAFT journal (must be excluded from both P&L and journal drill-down).
        UUID otherRevAcct = createCustomFinanceAccount(propAlpha.getId(), "4190", "Other Homestay Services", "REVENUE", "OTHER_REVENUE", "CREDIT", false, true);
        UUID contraRevAcct = createCustomFinanceAccount(propAlpha.getId(), "4990", "Promotional Revenue Discounts", "REVENUE", "CONTRA_REVENUE", "DEBIT", true, true);
        UUID inactiveRevAcct = createCustomFinanceAccount(propAlpha.getId(), "4195", "Legacy Breakfast Package", "REVENUE", "OTHER_REVENUE", "CREDIT", false, false);
        UUID cashAcct = findAccountId(propAlpha.getId(), "1010");
        UUID roomRevAcct = findAccountId(propAlpha.getId(), "4000");

        postManualJournal(propAlpha.getId(), propertyToday, "JE-20A-OTHREV", "POSTED", "STANDARD",
                cashAcct, otherRevAcct, new BigDecimal("500.00"), "Other service revenue");
        postManualJournal(propAlpha.getId(), propertyToday, "JE-20A-CONTRA", "POSTED", "STANDARD",
                contraRevAcct, cashAcct, new BigDecimal("200.00"), "Contra revenue discount");
        postManualJournal(propAlpha.getId(), propertyToday, "JE-20A-INACT", "POSTED", "STANDARD",
                cashAcct, inactiveRevAcct, new BigDecimal("150.00"), "Historical inactive revenue");
        postManualJournal(propAlpha.getId(), propertyToday, "JE-20A-DRAFT", "DRAFT", "STANDARD",
                cashAcct, roomRevAcct, new BigDecimal("9999.00"), "Unposted draft");

        // 6. Post transaction on propBeta (must never leak into propAlpha)
        UUID betaCash = findAccountId(propBeta.getId(), "1010");
        UUID betaRev = findAccountId(propBeta.getId(), "4000");
        postManualJournal(propBeta.getId(), propertyToday, "JE-BETA-1", "POSTED", "STANDARD",
                betaCash, betaRev, new BigDecimal("88888.00"), "Beta revenue");

        // Reconcile P&L against Dashboard for propAlpha
        LocalDate from = propertyToday.minusDays(2);
        LocalDate to = propertyToday;
        FinanceDashboardResponse dash = fetchDashboard(propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to);
        FinanceProfitLossResponse pl = fetchProfitLoss(propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to);

        // Expected: Room 3500 + Other 500 + Inactive 150 - Contra 200 = 3950.00
        assertThat(pl.getTotalRevenue()).isEqualByComparingTo("3950.00");
        assertThat(pl.getOperatingExpensesExcludingDepreciation()).isEqualByComparingTo("1234.56");
        assertThat(pl.getDepreciationExpense()).isEqualByComparingTo("500.00");
        assertThat(pl.getTotalExpenses()).isEqualByComparingTo("1734.56");
        assertThat(pl.getOperatingResultBeforeDepreciation()).isEqualByComparingTo("2715.44");
        assertThat(pl.getNetAccountingProfit()).isEqualByComparingTo("2215.44");

        // Exact reconciliation with Dashboard
        assertThat(pl.getTotalRevenue()).isEqualByComparingTo(dash.getPeriodMetrics().getTotalOperatingRevenue());
        assertThat(pl.getOperatingExpensesExcludingDepreciation())
                .isEqualByComparingTo(dash.getPeriodMetrics().getOperatingExpensesExcludingDepreciation());
        assertThat(pl.getDepreciationExpense()).isEqualByComparingTo(dash.getPeriodMetrics().getDepreciationExpense());
        assertThat(pl.getOperatingResultBeforeDepreciation())
                .isEqualByComparingTo(dash.getPeriodMetrics().getOperatingResultBeforeDepreciation());
        assertThat(pl.getNetAccountingProfit()).isEqualByComparingTo(dash.getPeriodMetrics().getNetAccountingProfit());

        // Account-level breakdowns sum exactly to P&L totals
        BigDecimal sumRevLines = pl.getRevenueAccounts().stream()
                .map(FinanceProfitLossResponse.AccountLine::getNetAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumOpExpLines = pl.getOperatingExpenseAccounts().stream()
                .map(FinanceProfitLossResponse.AccountLine::getNetAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal sumDeprLines = pl.getDepreciationAccounts().stream()
                .map(FinanceProfitLossResponse.AccountLine::getNetAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        assertThat(sumRevLines).isEqualByComparingTo(pl.getTotalRevenue());
        assertThat(sumOpExpLines).isEqualByComparingTo(pl.getOperatingExpensesExcludingDepreciation());
        assertThat(sumDeprLines).isEqualByComparingTo(pl.getDepreciationExpense());

        // Inactive historical account & contra revenue present with exact signed netAmount
        assertThat(pl.getRevenueAccounts())
                .anySatisfy(a -> {
                    assertThat(a.getAccountCode()).isEqualTo("4195");
                    assertThat(a.isActive()).isFalse();
                    assertThat(a.getNetAmount()).isEqualByComparingTo("150.00");
                })
                .anySatisfy(a -> {
                    assertThat(a.getAccountCode()).isEqualTo("4990");
                    assertThat(a.isContra()).isTrue();
                    assertThat(a.getNetAmount()).isEqualByComparingTo("-200.00");
                });

        // Journal drill-down pagination & ordering & full double-entry context
        FinanceJournalEntriesResponse page0 = fetchJournalEntries(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, null, 0, 3
        );
        FinanceJournalEntriesResponse page1 = fetchJournalEntries(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, null, 1, 3
        );
        assertThat(page0.getTotalElements()).isEqualTo(12L); // 9 API journals + 3 posted manual journals (DRAFT excluded)
        assertThat(page0.getTotalPages()).isEqualTo(4);
        assertThat(page0.isHasNext()).isTrue();
        assertThat(page0.isHasPrevious()).isFalse();
        assertThat(page0.getEntries()).hasSize(3);
        assertThat(page1.getEntries()).hasSize(3);

        Set<UUID> seenIds = new HashSet<>();
        page0.getEntries().forEach(e -> {
            assertThat(e.getStatus()).isNotEqualTo("DRAFT");
            assertThat(seenIds.add(e.getId())).isTrue();
        });
        page1.getEntries().forEach(e -> assertThat(seenIds.add(e.getId())).isTrue());

        // Filter by accountCode=4000 preserves BOTH debit (Guest AR 1100) and credit (Room Revenue 4000) lines
        FinanceJournalEntriesResponse roomFiltered = fetchJournalEntries(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, "4000", 0, 25
        );
        assertThat(roomFiltered.getTotalElements()).isEqualTo(1L);
        assertThat(roomFiltered.getEntries().get(0).getLines()).hasSize(2);
        assertThat(roomFiltered.getEntries().get(0).getLines())
                .extracting(FinanceJournalEntriesResponse.JournalLineItem::getAccountCode)
                .containsExactlyInAnyOrder("1100", "4000");

        // Unknown accountCode or cross-property accountCode rejected (400)
        String token = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/journal-entries?from=" + from + "&to=" + to + "&accountCode=9999")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());

        createCustomFinanceAccount(propBeta.getId(), "4888", "Beta Only Acct", "REVENUE", "OTHER_REVENUE", "CREDIT", false, true);
        mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/journal-entries?from=" + from + "&to=" + to + "&accountCode=4888")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());
    }

    @Test
    void crossPeriodReversalsSamePeriodReversalsNegativeProfitAndLargeDecimals() throws Exception {
        LocalDate novDate = propertyToday.minusMonths(1).withDayOfMonth(15);
        LocalDate novStart = novDate.withDayOfMonth(1);
        LocalDate novEnd = novDate.withDayOfMonth(novDate.lengthOfMonth());
        LocalDate decDate = propertyToday;
        LocalDate decStart = decDate.withDayOfMonth(1);

        UUID cashAcct = findAccountId(propAlpha.getId(), "1010");
        UUID roomRevAcct = findAccountId(propAlpha.getId(), "4000");
        UUID utilExpAcct = findAccountId(propAlpha.getId(), "5020");

        // 1. Original posted in previous month (November), reversed in current month (December)
        UUID origNovId = postManualJournal(propAlpha.getId(), novDate, "JE-20A-NOV-1", "POSTED", "STANDARD",
                cashAcct, roomRevAcct, new BigDecimal("3000.00"), "Nov room rev");
        UUID decPeriodId = findAccountingPeriodId(propAlpha.getId(), decDate);
        UUID revDecId = adminJdbcTemplate.queryForObject(
                "SELECT fn_reverse_journal_entry(?::UUID, ?::DATE, ?::UUID, ?, ?, ?, ?::DATE)",
                UUID.class,
                origNovId, decDate, decPeriodId, "JE-20A-REV-DEC", "Cross-period reversal", "admin", decDate
        );

        // November retains original +3000.00
        FinanceProfitLossResponse novPl = fetchProfitLoss(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, novStart, novEnd
        );
        assertThat(novPl.getTotalRevenue()).isEqualByComparingTo("3000.00");
        assertThat(novPl.getNetAccountingProfit()).isEqualByComparingTo("3000.00");

        // December reflects reversal -3000.00 (negative period profit)
        FinanceProfitLossResponse decPl = fetchProfitLoss(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, decStart, decDate
        );
        assertThat(decPl.getTotalRevenue()).isEqualByComparingTo("-3000.00");
        assertThat(decPl.getNetAccountingProfit()).isEqualByComparingTo("-3000.00");

        // Combined period nets to 0.00
        FinanceProfitLossResponse combinedPl = fetchProfitLoss(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, novStart, decDate
        );
        assertThat(combinedPl.getTotalRevenue()).isEqualByComparingTo("0.00");
        assertThat(combinedPl.getNetAccountingProfit()).isEqualByComparingTo("0.00");

        // Journal drill-down exposes reversal link identifiers
        FinanceJournalEntriesResponse combinedJournals = fetchJournalEntries(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, novStart, decDate, null, 0, 25
        );
        assertThat(combinedJournals.getEntries()).hasSize(2);
        assertThat(combinedJournals.getEntries().get(0).getId()).isEqualTo(revDecId);
        assertThat(combinedJournals.getEntries().get(0).getEntryType()).isEqualTo("REVERSAL");
        assertThat(combinedJournals.getEntries().get(0).getReversalOfEntryId()).isEqualTo(origNovId);
        assertThat(combinedJournals.getEntries().get(1).getId()).isEqualTo(origNovId);
        assertThat(combinedJournals.getEntries().get(1).getStatus()).isEqualTo("REVERSED");
        assertThat(combinedJournals.getEntries().get(1).getReversedByEntryId()).isEqualTo(revDecId);

        // 2. Same-period reversal + large precision expense (999999999.99) -> net -999999999.99
        UUID sameOrigId = postManualJournal(propAlpha.getId(), decDate, "JE-20A-SAME-1", "POSTED", "STANDARD",
                cashAcct, roomRevAcct, new BigDecimal("123456.78"), "Same period");
        adminJdbcTemplate.queryForObject(
                "SELECT fn_reverse_journal_entry(?::UUID, ?::DATE, ?::UUID, ?, ?, ?, ?::DATE)",
                UUID.class,
                sameOrigId, decDate, decPeriodId, "JE-20A-SAME-REV", "Same-period reversal", "admin", decDate
        );
        postManualJournal(propAlpha.getId(), decDate, "JE-20A-LARGE-EXP", "POSTED", "STANDARD",
                utilExpAcct, cashAcct, new BigDecimal("999999999.99"), "Large expense");

        FinanceProfitLossResponse combinedAfter = fetchProfitLoss(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, novStart, decDate
        );
        assertThat(combinedAfter.getTotalRevenue()).isEqualByComparingTo("0.00");
        assertThat(combinedAfter.getOperatingExpensesExcludingDepreciation()).isEqualByComparingTo("999999999.99");
        assertThat(combinedAfter.getNetAccountingProfit()).isEqualByComparingTo("-999999999.99");
    }

    @Test
    void multiLineAccountFilterDeduplicationInactiveAccountAndOutOfRangePagination() throws Exception {
        UUID cashAcct = findAccountId(propAlpha.getId(), "1010");
        UUID roomRevAcct = findAccountId(propAlpha.getId(), "4000");
        UUID inactiveRevAcct = createCustomFinanceAccount(
                propAlpha.getId(), "4195", "Legacy Breakfast", "REVENUE", "OTHER_REVENUE", "CREDIT", false, false
        );

        // Post a 3-line journal where account 4000 appears TWICE on the same journal
        UUID periodId = findAccountingPeriodId(propAlpha.getId(), propertyToday);
        UUID multiEntryId = UUID.randomUUID();
        adminJdbcTemplate.execute("ALTER TABLE finance_journal_entries DISABLE TRIGGER USER; ALTER TABLE finance_journal_lines DISABLE TRIGGER USER;");
        try {
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, total_amount, posted_at, posted_by, created_by) " +
                            "VALUES (?, ?, ?, 'JE-20A-MULTI', ?, ?, 'STANDARD', 'POSTED', 'INR', 'Split room revenue', 300.00, CURRENT_TIMESTAMP, 'test', 'test')",
                    multiEntryId, propAlpha.getId(), periodId, Date.valueOf(propertyToday), Date.valueOf(propertyToday)
            );
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, ?, 1, 300.00, 0.00, 'Cash receipt')",
                    UUID.randomUUID(), propAlpha.getId(), multiEntryId, cashAcct
            );
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, ?, 2, 0.00, 100.00, 'Room portion 1')",
                    UUID.randomUUID(), propAlpha.getId(), multiEntryId, roomRevAcct
            );
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, ?, 3, 0.00, 200.00, 'Room portion 2')",
                    UUID.randomUUID(), propAlpha.getId(), multiEntryId, roomRevAcct
            );
        } finally {
            adminJdbcTemplate.execute("ALTER TABLE finance_journal_entries ENABLE TRIGGER USER; ALTER TABLE finance_journal_lines ENABLE TRIGGER USER;");
        }

        postManualJournal(propAlpha.getId(), propertyToday.minusDays(1), "JE-20A-HIST", "POSTED", "STANDARD",
                cashAcct, inactiveRevAcct, new BigDecimal("250.00"), "Historical inactive revenue");

        LocalDate from = propertyToday.minusDays(2);
        LocalDate to = propertyToday;

        // 1. Multi-line accountCode=4000 returns distinct entry ONCE with all 3 lines in lineNumber order
        FinanceJournalEntriesResponse multiFiltered = fetchJournalEntries(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, "4000", 0, 25
        );
        assertThat(multiFiltered.getTotalElements()).isEqualTo(1L);
        assertThat(multiFiltered.getEntries()).hasSize(1);
        FinanceJournalEntriesResponse.JournalEntryItem item = multiFiltered.getEntries().get(0);
        assertThat(item.getId()).isEqualTo(multiEntryId);
        assertThat(item.getTotalAmount()).isEqualByComparingTo("300.00");
        assertThat(item.getLines()).hasSize(3);
        assertThat(item.getLines())
                .extracting(FinanceJournalEntriesResponse.JournalLineItem::getLineNumber)
                .containsExactly(1, 2, 3);
        assertThat(item.getLines())
                .extracting(FinanceJournalEntriesResponse.JournalLineItem::getAccountCode)
                .containsExactly("1010", "4000", "4000");

        // 2. Inactive historical accountCode=4195 remains queryable
        FinanceJournalEntriesResponse inactiveFiltered = fetchJournalEntries(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, "4195", 0, 25
        );
        assertThat(inactiveFiltered.getTotalElements()).isEqualTo(1L);
        assertThat(inactiveFiltered.getEntries().get(0).getEntryNumber()).isEqualTo("JE-20A-HIST");

        // 3. Stable ordering DESC (today's JE-20A-MULTI before yesterday's JE-20A-HIST)
        FinanceJournalEntriesResponse allEntries = fetchJournalEntries(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, null, 0, 25
        );
        assertThat(allEntries.getEntries())
                .extracting(FinanceJournalEntriesResponse.JournalEntryItem::getEntryNumber)
                .containsExactly("JE-20A-MULTI", "JE-20A-HIST");

        // 4. Out-of-range page and large page number do not overflow or error
        for (int p : List.of(99, 100_000_000)) {
            FinanceJournalEntriesResponse emptyPage = fetchJournalEntries(
                    propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, null, p, 25
            );
            assertThat(emptyPage.getPage()).isEqualTo(p);
            assertThat(emptyPage.getTotalElements()).isEqualTo(2L);
            assertThat(emptyPage.getTotalPages()).isEqualTo(1);
            assertThat(emptyPage.isHasPrevious()).isTrue();
            assertThat(emptyPage.isHasNext()).isFalse();
            assertThat(emptyPage.getEntries()).isEmpty();
        }
    }

    private FinanceDashboardResponse fetchDashboard(UUID propertyId, UUID staffId, String email, LocalDate from, LocalDate to) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/properties/" + propertyId + "/finance/dashboard?preset=CUSTOM&from=" + from + "&to=" + to)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(staffId, email)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), FinanceDashboardResponse.class);
    }

    private FinanceProfitLossResponse fetchProfitLoss(UUID propertyId, UUID staffId, String email, LocalDate from, LocalDate to) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/properties/" + propertyId + "/finance/profit-loss?from=" + from + "&to=" + to)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(staffId, email)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), FinanceProfitLossResponse.class);
    }

    private FinanceJournalEntriesResponse fetchJournalEntries(
            UUID propertyId, UUID staffId, String email, LocalDate from, LocalDate to, String accountCode, int page, int size
    ) throws Exception {
        StringBuilder url = new StringBuilder("/api/v1/properties/")
                .append(propertyId)
                .append("/finance/journal-entries?from=").append(from)
                .append("&to=").append(to)
                .append("&page=").append(page)
                .append("&size=").append(size);
        if (accountCode != null) {
            url.append("&accountCode=").append(accountCode);
        }
        MvcResult result = mockMvc.perform(get(url.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(staffId, email)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), FinanceJournalEntriesResponse.class);
    }

    private UUID createCustomFinanceAccount(
            UUID propertyId, String code, String name, String type, String category, String normalBalance, boolean contra, boolean active
    ) {
        UUID id = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO finance_accounts (id, property_id, account_code, account_name, account_type, account_category, normal_balance, is_contra, is_allow_posting, is_system_account, is_active) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, ?, TRUE, FALSE, ?)",
                id, propertyId, code, name, type, category, normalBalance, contra, active
        );
        return id;
    }

    private UUID postManualJournal(
            UUID propertyId, LocalDate accountingDate, String entryNumber, String status, String entryType,
            UUID debitAccountId, UUID creditAccountId, BigDecimal amount, String description
    ) {
        UUID periodId = findAccountingPeriodId(propertyId, accountingDate);
        UUID entryId = UUID.randomUUID();
        adminJdbcTemplate.execute("ALTER TABLE finance_journal_entries DISABLE TRIGGER USER; ALTER TABLE finance_journal_lines DISABLE TRIGGER USER;");
        try {
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, total_amount, posted_at, posted_by, created_by) " +
                            "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'INR', ?, ?, CURRENT_TIMESTAMP, 'test', 'test')",
                    entryId, propertyId, periodId, entryNumber, Date.valueOf(accountingDate), Date.valueOf(accountingDate), entryType, status, description, amount
            );
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, ?, 1, ?, 0.00, ?)",
                    UUID.randomUUID(), propertyId, entryId, debitAccountId, amount, description
            );
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, ?, 2, 0.00, ?, ?)",
                    UUID.randomUUID(), propertyId, entryId, creditAccountId, amount, description
            );
        } finally {
            adminJdbcTemplate.execute("ALTER TABLE finance_journal_entries ENABLE TRIGGER USER; ALTER TABLE finance_journal_lines ENABLE TRIGGER USER;");
        }
        return entryId;
    }

    private UUID findAccountingPeriodId(UUID propertyId, LocalDate date) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND ? BETWEEN start_date AND end_date LIMIT 1",
                UUID.class, propertyId, Date.valueOf(date)
        );
    }

    private UUID findAccountId(UUID propertyId, String accountCode) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = ?",
                UUID.class, propertyId, accountCode
        );
    }

    private void ensureAccountingPeriodsCover(UUID propertyId, LocalDate start, LocalDate end) {
        LocalDate cursor = start.withDayOfMonth(1);
        LocalDate limit = end.withDayOfMonth(1);
        int periodNum = 10;
        while (!cursor.isAfter(limit)) {
            LocalDate pEnd = cursor.withDayOfMonth(cursor.lengthOfMonth());
            Integer count = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM finance_accounting_periods WHERE property_id = ? AND ? BETWEEN start_date AND end_date",
                    Integer.class, propertyId, Date.valueOf(cursor)
            );
            if (count == null || count == 0) {
                adminJdbcTemplate.update(
                        "INSERT INTO finance_accounting_periods (property_id, period_name, fiscal_year, period_number, start_date, end_date, status) VALUES (?, ?, ?, ?, ?, ?, 'OPEN')",
                        propertyId, cursor.getYear() + "-" + String.format("%02d", cursor.getMonthValue()),
                        cursor.getYear(), periodNum++, Date.valueOf(cursor), Date.valueOf(pEnd)
                );
            }
            cursor = cursor.plusMonths(1);
        }
    }

    private Property createProperty(String code, String name) {
        Property p = new Property();
        p.setCode(code);
        p.setName(name);
        p.setAddressLine1("123 Finance Road");
        p.setCity("Bengaluru");
        p.setState("Karnataka");
        p.setCountry("India");
        p.setTimezone("Asia/Kolkata");
        p.setActive(true);
        return propertyRepository.save(p);
    }

    private RoomType createRoomType(UUID propertyId, String code, String name, BigDecimal rate) {
        RoomType rt = new RoomType();
        rt.setPropertyId(propertyId);
        rt.setCode(code);
        rt.setName(name);
        rt.setCategory(RoomTypeCategory.PRIVATE_ROOM);
        rt.setBaseOccupancy(2);
        rt.setMaxOccupancy(3);
        rt.setMaxExtraBeds(0);
        rt.setActive(true);
        return roomTypeRepository.save(rt);
    }

    private Room createRoom(UUID propertyId, UUID roomTypeId, String number) {
        Room r = new Room();
        r.setPropertyId(propertyId);
        r.setRoomTypeId(roomTypeId);
        r.setRoomNumber(number);
        r.setBaseOccupancy(2);
        r.setMaxOccupancy(3);
        r.setMaxExtraBeds(0);
        r.setBathroomCount(1);
        r.setStatus(RoomStatus.AVAILABLE);
        r.setHousekeepingStatus(HousekeepingStatus.CLEAN);
        r.setActive(true);
        return roomRepository.save(r);
    }

    private Guest createGuest(String email, String name) {
        Guest g = new Guest();
        g.setName(name);
        g.setEmail(email);
        g.setPhone("+919800000190");
        g.setActive(true);
        return guestRepository.save(g);
    }

    private Reservation createCheckedInReservation(
            UUID propertyId, UUID guestId, UUID bookingSourceId, UUID roomTypeId, UUID roomId,
            LocalDate checkIn, LocalDate checkOut, BigDecimal unitPrice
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
        res.setStatus(ReservationStatus.CHECKED_IN);
        res = reservationRepository.save(res);

        ReservationRoom rr = new ReservationRoom();
        rr.setReservationId(res.getId());
        rr.setRoomTypeId(roomTypeId);
        rr.setQuantity(1);
        rr.setCancelledQuantity(0);
        rr.setUnitPrice(unitPrice);
        rr.setSubtotal(unitPrice);
        rr.setStatus(ReservationRoomStatus.CONFIRMED);
        rr = reservationRoomRepository.save(rr);

        RoomAssignment ra = new RoomAssignment();
        ra.setReservationRoomId(rr.getId());
        ra.setRoomId(roomId);
        ra.setAssignedFrom(checkIn);
        ra.setAssignedUntil(checkOut);
        ra.setStatus(RoomAssignmentStatus.ASSIGNED);
        roomAssignmentRepository.save(ra);
        return res;
    }

    private UUID createGlobalSuperAdmin(String email) {
        UUID id = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, created_at, updated_at) VALUES (?, ?, ?, 'Super', 'Admin', '+919800000001', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                id, email, VALID_BCRYPT_HASH
        );
        adminJdbcTemplate.update(
                "INSERT INTO staff_global_roles (staff_user_id, role_code, assigned_at) VALUES (?, 'SUPER_ADMIN', CURRENT_TIMESTAMP)",
                id
        );
        return id;
    }

    private UUID createPropertyStaff(String email, UUID propertyId, StaffRole role) {
        UUID id = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, created_at, updated_at) VALUES (?, ?, ?, 'Test', 'Staff', '+919800000002', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
                id, email, VALID_BCRYPT_HASH
        );
        adminJdbcTemplate.update(
                "INSERT INTO staff_property_roles (staff_user_id, property_id, role_code, assigned_at) VALUES (?, ?, ?, CURRENT_TIMESTAMP)",
                id, propertyId, role.getCode()
        );
        return id;
    }

    private String tokenFor(UUID staffId, String email) {
        return accessTokenService.generateAccessToken(new AuthenticatedStaff(staffId, email, "Test", "Staff", "+919876543210")).token();
    }

    private void setAuthenticatedStaff(UUID staffId, String email) {
        AuthenticatedStaffPrincipal principal = new AuthenticatedStaffPrincipal(staffId, email, "Test", "Staff");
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
                "ALTER TABLE supplier_bill_payments DISABLE TRIGGER USER; " +
                "ALTER TABLE operating_expenses DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_vendors DISABLE TRIGGER USER; " +
                "ALTER TABLE fixed_asset_depreciation_entries DISABLE TRIGGER USER; " +
                "ALTER TABLE property_depreciation_policies DISABLE TRIGGER USER; " +
                "ALTER TABLE fixed_assets DISABLE TRIGGER USER; " +
                "ALTER TABLE property_asset_policies DISABLE TRIGGER USER; " +
                "ALTER TABLE owner_capital_contributions DISABLE TRIGGER USER; " +
                "ALTER TABLE property_owners DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_journal_lines DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_journal_entries DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_audit_events DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_accounting_periods DISABLE TRIGGER USER; " +
                "ALTER TABLE property_financial_settings DISABLE TRIGGER USER;"
        );
        try {
            adminJdbcTemplate.execute(
                    "DELETE FROM staff_security_audit_events WHERE email LIKE '%" + TEST_DOMAIN + "'; " +
                    "DELETE FROM staff_global_roles WHERE staff_user_id IN (SELECT id FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'); " +
                    "DELETE FROM staff_property_roles WHERE staff_user_id IN (SELECT id FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'); " +
                    "DELETE FROM staff_users WHERE email LIKE '%" + TEST_DOMAIN + "'; " +
                    "DELETE FROM guest_ar_collections WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM guest_deposit_applications WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM guest_advance_receipts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM guest_earned_accommodation_charges WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM guest_folio_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM guest_folio_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM guest_folios WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM supplier_bill_payments WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM operating_expenses WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM finance_vendors WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM fixed_asset_depreciation_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM property_depreciation_policies WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM fixed_assets WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM property_asset_policies WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM owner_capital_contributions WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM property_owners WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM api_idempotency_keys WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM room_assignments WHERE room_id IN (SELECT id FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA'))); " +
                    "DELETE FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA'))); " +
                    "DELETE FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM guest_property_associations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM room_types WHERE property_id IN (SELECT id FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('PL_ALPHA', 'PL_BETA'); " +
                    "DELETE FROM guests WHERE email IN ('guest20a@test-20a.com');"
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
                    "ALTER TABLE supplier_bill_payments ENABLE TRIGGER USER; " +
                    "ALTER TABLE operating_expenses ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_vendors ENABLE TRIGGER USER; " +
                    "ALTER TABLE fixed_asset_depreciation_entries ENABLE TRIGGER USER; " +
                    "ALTER TABLE property_depreciation_policies ENABLE TRIGGER USER; " +
                    "ALTER TABLE fixed_assets ENABLE TRIGGER USER; " +
                    "ALTER TABLE property_asset_policies ENABLE TRIGGER USER; " +
                    "ALTER TABLE owner_capital_contributions ENABLE TRIGGER USER; " +
                    "ALTER TABLE property_owners ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_journal_lines ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_journal_entries ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_accounting_periods ENABLE TRIGGER USER; " +
                    "ALTER TABLE property_financial_settings ENABLE TRIGGER USER;"
            );
        }
    }
}
