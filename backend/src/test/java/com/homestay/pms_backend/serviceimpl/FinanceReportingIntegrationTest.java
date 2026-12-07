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
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
@DisplayName("Step 3.4.3.13B.19B: Property Finance Reporting Dashboard Integration Tests")
class FinanceReportingIntegrationTest {

    private static final String TEST_DOMAIN = "@test-19b-fin.com";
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
        propAlpha = createProperty("FIN_ALPHA", "La Vivante Finance Test");
        propBeta = createProperty("FIN_BETA", "Other Property Finance Test");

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
        accountantBetaId = createPropertyStaff("betaacc" + TEST_DOMAIN, propBeta.getId(), StaffRole.ACCOUNTANT);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    @DisplayName("A/W/N/O/P/Q: Zero-activity property returns 0.00s, RBAC enforces 200/403/404/401")
    void zeroActivityAndAuthorizationMatrix() throws Exception {
        // N: SUPER_ADMIN, PROPERTY_ADMIN, ACCOUNTANT -> 200 with exact 0.00 balances
        for (UUID staffId : new UUID[]{superAdminId, propAdminAlphaId, accountantAlphaId}) {
            String email = staffId.equals(superAdminId) ? "superadmin" + TEST_DOMAIN
                    : staffId.equals(propAdminAlphaId) ? "propadmin" + TEST_DOMAIN : "accountant" + TEST_DOMAIN;
            FinanceDashboardResponse resp = fetchDashboard(propAlpha.getId(), tokenFor(staffId, email), null);

            assertThat(resp.getMetadata().getPropertyId()).isEqualTo(propAlpha.getId());
            assertThat(resp.getMetadata().getPropertyName()).isEqualTo("La Vivante Finance Test");
            assertThat(resp.getMetadata().getCurrency()).isEqualTo("INR");
            assertThat(resp.getMetadata().getPropertyTimezone()).isEqualTo("Asia/Kolkata");
            assertThat(resp.getMetadata().getFrom()).isEqualTo(propertyToday.withDayOfMonth(1));
            assertThat(resp.getMetadata().getTo()).isEqualTo(propertyToday);
            assertThat(resp.getMetadata().getAsOf()).isEqualTo(propertyToday);

            assertThat(resp.getPeriodMetrics().getRoomRevenue()).isEqualByComparingTo("0.00");
            assertThat(resp.getPeriodMetrics().getTotalOperatingRevenue()).isEqualByComparingTo("0.00");
            assertThat(resp.getPeriodMetrics().getOperatingExpensesExcludingDepreciation()).isEqualByComparingTo("0.00");
            assertThat(resp.getPeriodMetrics().getDepreciationExpense()).isEqualByComparingTo("0.00");
            assertThat(resp.getPeriodMetrics().getOperatingResultBeforeDepreciation()).isEqualByComparingTo("0.00");
            assertThat(resp.getPeriodMetrics().getNetAccountingProfit()).isEqualByComparingTo("0.00");

            assertThat(resp.getAsOfBalances().getCash()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getBank()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getPaymentGatewayClearing()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getGuestAr()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getUnappliedGuestAdvances()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getAccountsPayable()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getOwnerCapitalContributions()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getFixedAssetGrossCost()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getAccumulatedDepreciation()).isEqualByComparingTo("0.00");
            assertThat(resp.getAsOfBalances().getFixedAssetNetBookValue()).isEqualByComparingTo("0.00");

            assertThat(resp.getReconciliation().isTrialBalanceBalanced()).isTrue();
            assertThat(resp.getReconciliation().isBalanceSheetBalanced()).isTrue();
            assertThat(resp.getReconciliation().isGuestArSubledgerReconciled()).isTrue();
            assertThat(resp.getReconciliation().isUnappliedAdvancesSubledgerReconciled()).isTrue();
        }

        // O: RECEPTIONIST & VIEWER -> 403
        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propAlpha.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(receptionistAlphaId, "recep" + TEST_DOMAIN)))
                .andExpect(status().isForbidden());
        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propAlpha.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(viewerAlphaId, "viewer" + TEST_DOMAIN)))
                .andExpect(status().isForbidden());

        // P: Cross-property staff -> 404
        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propAlpha.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantBetaId, "betaacc" + TEST_DOMAIN)))
                .andExpect(status().isNotFound());

        // Q: Unauthenticated -> 401
        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propAlpha.getId()))
                .andExpect(status().isUnauthorized());
    }

    @Test
    @DisplayName("B-G/L/M/T/U/X: Real V16-V24 postings + contra revenue + multi-property isolation + exact reconciliation")
    void realSourcePostingsAndMultiPropertyIsolation() throws Exception {
        setAuthenticatedStaff(propAdminAlphaId, "propadmin" + TEST_DOMAIN);

        // 1. Setup Guest Stay & Folio on Property Alpha (checkIn = yesterday, checkOut = tomorrow)
        RoomType rtAlpha = createRoomType(propAlpha.getId(), "DLX_A", "Deluxe A", new BigDecimal("3000.00"));
        Room roomAlpha = createRoom(propAlpha.getId(), rtAlpha.getId(), "101");
        Guest guestAlpha = createGuest("alpha@test-19b.com", "Asha Guest");
        BookingSource directSource = bookingSourceRepository.findAll().stream().findFirst().orElseThrow();
        Reservation resAlpha = createCheckedInReservation(
                propAlpha.getId(), guestAlpha.getId(), directSource.getId(), rtAlpha.getId(), roomAlpha.getId(),
                propertyToday.minusDays(1), propertyToday.plusDays(1), new BigDecimal("3000.00")
        );
        FolioResponse folio = folioService.getOrCreateFolioForReservation(resAlpha.getId());

        // V16: ₹1,000.00 UPI advance (Bank 1020 +1000, Advance Liability 2100 +1000)
        AdvanceReceiptCreateRequest advReq = new AdvanceReceiptCreateRequest();
        advReq.setAmount(new BigDecimal("1000.00"));
        advReq.setPaymentMethod(PaymentMethod.UPI);
        advReq.setPaymentDate(propertyToday);
        advReq.setExternalReference("UTR-19B-001");
        advReq.setVerified(true);
        advReq.setVerificationNotes("Bank verified");
        var advResp = advanceReceiptService.recordAdvanceReceiptIdempotent(folio.getId(), "adv-19b-1", advReq).data();

        // V17: Post ₹3,000.00 earned room charge (AR 1100 +3000, Room Revenue 4000 +3000)
        EarnedChargePostRequest earnedReq = new EarnedChargePostRequest();
        earnedReq.setServiceDate(propertyToday.minusDays(1));
        earnedChargeService.postEarnedAccommodationChargesIdempotent(folio.getId(), "earn-19b-1", earnedReq);

        // V18: Apply ₹1,000.00 advance against AR (2100 -1000, AR 1100 -1000 -> AR=2000, Unapplied=0)
        DepositApplicationRequest depReq = new DepositApplicationRequest();
        depReq.setAdvanceReceiptId(advResp.getId());
        depReq.setAmount(new BigDecimal("1000.00"));
        depositApplicationService.applyDepositIdempotent(folio.getId(), "dep-19b-1", depReq);

        // V24: Collect ₹1,200.00 Cash partial AR settlement (Cash 1010 +1200, AR 1100 -1200 -> AR=800)
        GuestArCollectionCreateRequest arReq = new GuestArCollectionCreateRequest();
        arReq.setAmount(new BigDecimal("1200.00"));
        arReq.setPaymentMethod(PaymentMethod.CASH);
        arReq.setPaymentDate(propertyToday);
        arReq.setVerified(true);
        guestArCollectionService.collectGuestArIdempotent(folio.getId(), "ar-19b-1", arReq);

        // V19: Owner Capital ₹50,000.00 Bank contribution (Bank 1020 +50000, Owner Capital 3010 +50000)
        PropertyOwnerCreateRequest ownerReq = new PropertyOwnerCreateRequest();
        ownerReq.setOwnerName("Meera Owner");
        ownerReq.setContactEmail("owner@test-19b.com");
        ownerReq.setContactPhone("+919800000001");
        UUID ownerId = ownerCapitalService.registerOwner(propAlpha.getId(), ownerReq).getId();

        OwnerCapitalContributionRequest capReq = new OwnerCapitalContributionRequest();
        capReq.setOwnerId(ownerId);
        capReq.setAmount(new BigDecimal("50000.00"));
        capReq.setCurrency("INR");
        capReq.setContributionMethod(OwnerContributionMethod.BANK_CONTRIBUTION);
        capReq.setTransactionDate(propertyToday);
        capReq.setAccountingDate(propertyToday);
        capReq.setExternalReference("NEFT-CAP-001");
        capReq.setBankCreditVerified(true);
        capReq.setVerificationNotes("Owner capital bank credit");
        ownerCapitalService.recordContributionIdempotent(propAlpha.getId(), "cap-19b-1", capReq);

        // V20 & V21: Operating expense ₹1,500.00 unpaid vendor bill (5100 +1500, AP 2010 +1500), then pay ₹600.00 Bank (AP 2010 -600, Bank 1020 -600)
        FinanceVendorCreateRequest vendorReq = new FinanceVendorCreateRequest();
        vendorReq.setVendorName("BESCOM Power");
        vendorReq.setContactEmail("bill@bescom.test");
        vendorReq.setContactPhone("+918012345678");
        UUID vendorId = operatingExpenseService.registerVendor(propAlpha.getId(), vendorReq).getId();

        OperatingExpenseCreateRequest expReq = new OperatingExpenseCreateRequest();
        expReq.setVendorId(vendorId);
        expReq.setExpenseCategory(OperatingExpenseCategory.UTILITIES);
        expReq.setPaymentType(ExpensePaymentType.VENDOR_BILL_UNPAID);
        expReq.setAmount(new BigDecimal("1500.00"));
        expReq.setCurrency("INR");
        expReq.setExpenseDate(propertyToday);
        expReq.setAccountingDate(propertyToday);
        expReq.setDescription("Electricity bill");
        expReq.setVendorInvoiceNumber("BILL-19B-1");
        expReq.setEvidenceReference("INV-BESCOM-19B");
        expReq.setNonCapitalExpenseConfirmed(true);
        expReq.setClassificationRationale("Monthly utility operating expense");
        OperatingExpenseResponse expResp = operatingExpenseService
                .recordExpenseIdempotent(propAlpha.getId(), "exp-19b-1", expReq).data();

        SupplierBillPaymentCreateRequest payReq = new SupplierBillPaymentCreateRequest();
        payReq.setPaymentMethod(SupplierPaymentMethod.BANK_PAYMENT);
        payReq.setAmount(new BigDecimal("600.00"));
        payReq.setCurrency("INR");
        payReq.setPaymentDate(propertyToday);
        payReq.setAccountingDate(propertyToday);
        payReq.setExternalReference("NEFT-BILL-1");
        payReq.setBankDebitVerified(true);
        payReq.setVerificationNotes("Partial vendor payment");
        supplierBillPaymentService.recordPaymentIdempotent(propAlpha.getId(), expResp.getId(), "pay-19b-1", payReq);

        // V22 & V23: Fixed Asset ₹12,000.00 Bank purchase (1520 +12000, Bank 1020 -12000) + ₹500.00 Depreciation (5400 +500, 1590 +500)
        PropertyAssetPolicyCreateRequest assetPol = new PropertyAssetPolicyCreateRequest();
        assetPol.setCapitalizationStatus(AssetCapitalizationStatus.APPROVED);
        assetPol.setTaxBasisStatus(AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED);
        assetPol.setCapitalizationThresholdAmount(new BigDecimal("5000.00"));
        assetPol.setCapitalizationRuleSummary("Assets >= 5000 capitalized");
        assetPol.setRepairsVsCapitalPolicy("Repairs expensed");
        assetPol.setInServiceDatePolicy("Depreciate from in-service date");
        assetPol.setSalvageValuePolicy("Zero salvage");
        assetPol.setDefaultDepreciationMethod(AssetDepreciationMethod.STRAIGHT_LINE);
        Map<FixedAssetCategory, Integer> lives = new java.util.EnumMap<>(FixedAssetCategory.class);
        for (FixedAssetCategory cat : FixedAssetCategory.values()) {
            lives.put(cat, 24);
        }
        assetPol.setCategoryUsefulLivesMonths(lives);
        assetPol.setSupportingPolicyReference("POL-ASSET-19B");
        assetPol.setEffectiveDate(propertyToday.minusDays(5));
        fixedAssetService.approveAssetPolicyIdempotent(propAlpha.getId(), "apol-19b-1", assetPol);

        FixedAssetCreateRequest assetReq = new FixedAssetCreateRequest();
        assetReq.setAssetName("Split AC Unit");
        assetReq.setAssetCategory(FixedAssetCategory.AIR_CONDITIONERS);
        assetReq.setDescription("Guest room split AC");
        assetReq.setAcquisitionMethod(FixedAssetAcquisitionMethod.BANK_PURCHASE);
        LocalDate prevMonthFirst = propertyToday.minusMonths(1).withDayOfMonth(1);
        assetReq.setAcquisitionDate(prevMonthFirst);
        assetReq.setInServiceDate(prevMonthFirst);
        assetReq.setAccountingDate(propertyToday);
        assetReq.setAcquisitionCost(new BigDecimal("12000.00"));
        assetReq.setUsefulLifeMonths(24);
        assetReq.setSalvageValue(BigDecimal.ZERO);
        assetReq.setDepreciationMethod(AssetDepreciationMethod.STRAIGHT_LINE);
        assetReq.setCurrency("INR");
        assetReq.setExternalReference("INV-AC-19B");
        assetReq.setEvidenceReference("PO-AC-19B");
        assetReq.setBankDebitVerified(true);
        assetReq.setVerificationNotes("AC vendor paid via bank");
        FixedAssetResponse assetResp = fixedAssetService.registerFixedAssetIdempotent(propAlpha.getId(), "asset-19b-1", assetReq).data();

        PropertyDepreciationPolicyCreateRequest depPol = new PropertyDepreciationPolicyCreateRequest();
        depPol.setStatus(DepreciationPolicyStatus.APPROVED);
        depPol.setPartialMonthConvention(PartialMonthConvention.FULL_MONTH_IN_SERVICE);
        depPol.setIdleAssetTreatment(IdleAssetDepreciationTreatment.CONTINUE_DEPRECIATION);
        depPol.setEffectiveDate(propertyToday.minusDays(5));
        depPol.setSupportingPolicyReference("POL-DEPR-19B");
        depPol.setApprovalRationale("Standard monthly SLM");
        fixedAssetDepreciationService.approveDepreciationPolicyIdempotent(propAlpha.getId(), "dpol-19b-1", depPol);

        FixedAssetDepreciationCreateRequest depRun = new FixedAssetDepreciationCreateRequest();
        depRun.setDepreciationMonth(prevMonthFirst);
        depRun.setAccountingDate(propertyToday);
        fixedAssetDepreciationService.postMonthlyDepreciationIdempotent(propAlpha.getId(), assetResp.getId(), "depr-19b-1", depRun);

        // L: Contra-revenue Discount (account 4900) ₹200.00 Dr 4900 / Cr 1100 (or Cash 1010) -> let's post Dr 4900 / Cr 1010 ₹200.00
        postManualJournal(propAlpha.getId(), "JE-DISC-19B", propertyToday, "4900", "1010", new BigDecimal("200.00"));

        // Seed unrelated revenue on Property Beta (₹9,999.00) to prove M (multi-property isolation)
        postManualJournal(propBeta.getId(), "JE-BETA-999", propertyToday, "1010", "4000", new BigDecimal("9999.00"));

        FinanceDashboardResponse alpha = fetchDashboard(propAlpha.getId(), tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN), null);
        // Period metrics:
        // Room Revenue (4000) = 3000.00; Total Operating Revenue (4000 - 4900) = 2800.00
        // OpEx excl depr = 1500.00; Depr = 500.00
        // Operating Result before Depr = 2800 - 1500 = 1300.00; Net Profit = 1300 - 500 = 800.00
        assertThat(alpha.getPeriodMetrics().getRoomRevenue()).isEqualByComparingTo("3000.00");
        assertThat(alpha.getPeriodMetrics().getTotalOperatingRevenue()).isEqualByComparingTo("2800.00");
        assertThat(alpha.getPeriodMetrics().getOperatingExpensesExcludingDepreciation()).isEqualByComparingTo("1500.00");
        assertThat(alpha.getPeriodMetrics().getDepreciationExpense()).isEqualByComparingTo("500.00");
        assertThat(alpha.getPeriodMetrics().getOperatingResultBeforeDepreciation()).isEqualByComparingTo("1300.00");
        assertThat(alpha.getPeriodMetrics().getNetAccountingProfit()).isEqualByComparingTo("800.00");

        // As-of balances:
        // Cash = +1200 (AR) - 200 (disc refund) = 1000.00
        // Bank = +1000 (adv) + 50000 (cap) - 600 (AP pay) - 12000 (asset) = 38400.00
        // Guest AR = 3000 - 1000 - 1200 = 800.00
        // Unapplied Advances = 1000 - 1000 = 0.00
        // AP = 1500 - 600 = 900.00
        // Owner Capital = 50000.00
        // Fixed Asset Gross = 12000.00; Accum Depr = 500.00; NBV = 11500.00
        assertThat(alpha.getAsOfBalances().getCash()).isEqualByComparingTo("1000.00");
        assertThat(alpha.getAsOfBalances().getBank()).isEqualByComparingTo("38400.00");
        assertThat(alpha.getAsOfBalances().getGuestAr()).isEqualByComparingTo("800.00");
        assertThat(alpha.getAsOfBalances().getUnappliedGuestAdvances()).isEqualByComparingTo("0.00");
        assertThat(alpha.getAsOfBalances().getAccountsPayable()).isEqualByComparingTo("900.00");
        assertThat(alpha.getAsOfBalances().getOwnerCapitalContributions()).isEqualByComparingTo("50000.00");
        assertThat(alpha.getAsOfBalances().getFixedAssetGrossCost()).isEqualByComparingTo("12000.00");
        assertThat(alpha.getAsOfBalances().getAccumulatedDepreciation()).isEqualByComparingTo("500.00");
        assertThat(alpha.getAsOfBalances().getFixedAssetNetBookValue()).isEqualByComparingTo("11500.00");

        // Total Assets = 1000 + 38400 + 800 + 11500 = 51700.00; Liabilities = 900; Equity = 50000; Unclosed = 800 -> 50000+900+800 = 51700.00
        assertThat(alpha.getAsOfBalances().getTotalAssets()).isEqualByComparingTo("51700.00");
        assertThat(alpha.getAsOfBalances().getTotalLiabilities()).isEqualByComparingTo("900.00");
        assertThat(alpha.getAsOfBalances().getEquityAccountsBalance()).isEqualByComparingTo("50000.00");
        assertThat(alpha.getAsOfBalances().getUnclosedNetEarningsAsOf()).isEqualByComparingTo("800.00");

        assertThat(alpha.getReconciliation().isTrialBalanceBalanced()).isTrue();
        assertThat(alpha.getReconciliation().getTrialBalanceDifference()).isEqualByComparingTo("0.00");
        assertThat(alpha.getReconciliation().isBalanceSheetBalanced()).isTrue();
        assertThat(alpha.getReconciliation().getBalanceSheetEquationDifference()).isEqualByComparingTo("0.00");
        assertThat(alpha.getReconciliation().isGuestArSubledgerReconciled()).isTrue();
        assertThat(alpha.getReconciliation().isUnappliedAdvancesSubledgerReconciled()).isTrue();
    }

    @Test
    @DisplayName("H/I/J/K: Same-period & cross-period reversals across OPEN/CLOSED/LOCKED periods and as-of dates")
    void reversalAccountingAndPeriods() throws Exception {
        LocalDate novDate = propertyToday.minusMonths(2).withDayOfMonth(15);
        LocalDate decDate = propertyToday.minusMonths(1).withDayOfMonth(10);
        LocalDate novStart = novDate.withDayOfMonth(1);
        LocalDate novEnd = novDate.withDayOfMonth(novDate.lengthOfMonth());
        LocalDate decStart = decDate.withDayOfMonth(1);
        LocalDate decEnd = decDate.withDayOfMonth(decDate.lengthOfMonth());

        // H: Same-period reversal in Nov
        UUID samePeriodOrig = postManualJournal(propAlpha.getId(), "JE-SAME-ORIG", novDate, "1010", "4000", new BigDecimal("400.00"));
        reverseJournal(propAlpha.getId(), samePeriodOrig, novDate, "JE-SAME-REV");

        // I/J: Cross-period reversal (Original in Nov, Reversal in Dec)
        UUID crossOrig = postManualJournal(propAlpha.getId(), "JE-CROSS-ORIG", novDate, "1020", "4000", new BigDecimal("1000.00"));
        reverseJournal(propAlpha.getId(), crossOrig, decDate, "JE-CROSS-REV");

        // K: Close Nov period and Lock it (must stay included in reports!)
        closeAndLockPeriodForDate(propAlpha.getId(), novDate);

        // DRAFT entry (must NEVER be included)
        postDraftJournal(propAlpha.getId(), "JE-DRAFT-IGNORED", decDate, "1010", "4000", new BigDecimal("7777.00"));

        String token = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);

        // November report: retains cross-period original +1000, same-period nets to 0
        FinanceDashboardResponse novReport = fetchDashboard(
                propAlpha.getId(), token,
                String.format("preset=CUSTOM&from=%s&to=%s&asOf=%s", novStart, novEnd, novEnd)
        );
        assertThat(novReport.getPeriodMetrics().getRoomRevenue()).isEqualByComparingTo("1000.00");
        assertThat(novReport.getAsOfBalances().getCash()).isEqualByComparingTo("0.00");
        assertThat(novReport.getAsOfBalances().getBank()).isEqualByComparingTo("1000.00");

        // December report: shows opposite-signed -1000 activity; asOf Dec 31 nets bank to 0.00
        FinanceDashboardResponse decReport = fetchDashboard(
                propAlpha.getId(), token,
                String.format("preset=CUSTOM&from=%s&to=%s&asOf=%s", decStart, decEnd, decEnd)
        );
        assertThat(decReport.getPeriodMetrics().getRoomRevenue()).isEqualByComparingTo("-1000.00");
        assertThat(decReport.getAsOfBalances().getBank()).isEqualByComparingTo("0.00");

        // As-of day before reversal still shows 1000.00
        FinanceDashboardResponse beforeRevAsOf = fetchDashboard(
                propAlpha.getId(), token,
                String.format("preset=CUSTOM&from=%s&to=%s&asOf=%s", novStart, novEnd, decDate.minusDays(1))
        );
        assertThat(beforeRevAsOf.getAsOfBalances().getBank()).isEqualByComparingTo("1000.00");

        // Combined Nov..Dec nets to 0.00
        FinanceDashboardResponse combined = fetchDashboard(
                propAlpha.getId(), token,
                String.format("preset=CUSTOM&from=%s&to=%s&asOf=%s", novStart, decEnd, decEnd)
        );
        assertThat(combined.getPeriodMetrics().getRoomRevenue()).isEqualByComparingTo("0.00");
        assertThat(combined.getAsOfBalances().getBank()).isEqualByComparingTo("0.00");
        assertThat(combined.getReconciliation().isTrialBalanceBalanced()).isTrue();
    }

    @Test
    @DisplayName("R/S/V/Y: Presets, invalid ranges, missing required account, negative balances & decimal precision")
    void presetsValidationMissingAccountAndNegativeBalances() throws Exception {
        String token = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);

        // R: TODAY, THIS_MONTH, LAST_MONTH
        FinanceDashboardResponse todayResp = fetchDashboard(propAlpha.getId(), token, "preset=TODAY");
        assertThat(todayResp.getMetadata().getFrom()).isEqualTo(propertyToday);
        assertThat(todayResp.getMetadata().getTo()).isEqualTo(propertyToday);

        FinanceDashboardResponse lastMonthResp = fetchDashboard(propAlpha.getId(), token, "preset=LAST_MONTH");
        LocalDate prev = propertyToday.minusMonths(1);
        assertThat(lastMonthResp.getMetadata().getFrom()).isEqualTo(prev.withDayOfMonth(1));
        assertThat(lastMonthResp.getMetadata().getTo()).isEqualTo(prev.withDayOfMonth(prev.lengthOfMonth()));

        // S: Invalid date ranges -> 400
        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propAlpha.getId())
                        .param("preset", "CUSTOM")
                        .param("from", "2026-12-10")
                        .param("to", "2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propAlpha.getId())
                        .param("preset", "CUSTOM")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propAlpha.getId())
                        .param("preset", "BOGUS")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());

        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propAlpha.getId())
                        .param("preset", "CUSTOM")
                        .param("from", "2020-01-01")
                        .param("to", "2026-12-01")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isBadRequest());

        // Y: Negative cash & net loss with decimal precision (Cash expense 123.45 -> Cash -123.45, Net Profit -123.45)
        postManualJournal(propAlpha.getId(), "JE-NEG-19B", propertyToday, "5100", "1010", new BigDecimal("123.45"));
        FinanceDashboardResponse negResp = fetchDashboard(propAlpha.getId(), token, "preset=TODAY");
        assertThat(negResp.getAsOfBalances().getCash()).isEqualByComparingTo("-123.45");
        assertThat(negResp.getPeriodMetrics().getNetAccountingProfit()).isEqualByComparingTo("-123.45");
        assertThat(negResp.getReconciliation().isBalanceSheetBalanced()).isTrue();

        // V: Missing required account mapping -> 400 (delete USALI_CLEARING on propBeta)
        adminJdbcTemplate.update(
                "DELETE FROM finance_accounts WHERE property_id = ? AND standard_mapping_code = 'USALI_CLEARING'",
                propBeta.getId()
        );
        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propBeta.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantBetaId, "betaacc" + TEST_DOMAIN)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("USALI_CLEARING")));
    }

    @Test
    @DisplayName("Opening journal, inactive historical account, reversed V16 source, subledger mismatch & duplicate mapping")
    void openingJournalInactiveAccountReversedSourceDuplicateMappingAndSubledgerMismatch() throws Exception {
        setAuthenticatedStaff(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String token = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);

        LocalDate novDate = propertyToday.minusMonths(2).withDayOfMonth(15);
        LocalDate decDate = propertyToday.minusMonths(1).withDayOfMonth(10);

        // 1. OPENING journal (Dr 1010 Cash 5000.00 / Cr 3099 Opening Balance Equity 5000.00)
        postManualJournalWithType(propAlpha.getId(), "JE-OPEN-19C", novDate, "OPENING", "1010", "3099", new BigDecimal("5000.00"));

        // 2. Inactive historical account (4200 F&B Revenue +750.00, then deactivated)
        postManualJournal(propAlpha.getId(), "JE-FB-19C", propertyToday, "1010", "4200", new BigDecimal("750.00"));
        adminJdbcTemplate.update(
                "UPDATE finance_accounts SET is_active = FALSE WHERE property_id = ? AND account_code = '4200'",
                propAlpha.getId()
        );

        // 3. Real V16 Advance Receipt posted in Nov (600.00) and reversed in Dec -> subledger reconciled at both dates
        RoomType rtAlpha = createRoomType(propAlpha.getId(), "DLX_19C", "Deluxe 19C", new BigDecimal("2000.00"));
        Room roomAlpha = createRoom(propAlpha.getId(), rtAlpha.getId(), "19C");
        Guest guestAlpha = createGuest("alpha@test-19b.com", "Kavya 19C");
        BookingSource directSource = bookingSourceRepository.findAll().stream().findFirst().orElseThrow();
        Reservation resAlpha = createCheckedInReservation(
                propAlpha.getId(), guestAlpha.getId(), directSource.getId(), rtAlpha.getId(), roomAlpha.getId(),
                propertyToday.minusDays(1), propertyToday.plusDays(1), new BigDecimal("2000.00")
        );
        FolioResponse folio = folioService.getOrCreateFolioForReservation(resAlpha.getId());

        AdvanceReceiptCreateRequest advReq = new AdvanceReceiptCreateRequest();
        advReq.setAmount(new BigDecimal("600.00"));
        advReq.setPaymentMethod(PaymentMethod.CASH);
        advReq.setPaymentDate(novDate);
        advReq.setVerified(true);
        var advResp = advanceReceiptService.recordAdvanceReceiptIdempotent(folio.getId(), "adv-19c-rev", advReq).data();
        reverseJournal(propAlpha.getId(), advResp.getJournalEntryId(), decDate, "JE-ADV-REV-19C");

        // As-of Nov 20 (before reversal): Cash = 5000 + 600 = 5600, Unapplied Advances = 600, Subledger reconciled = true
        FinanceDashboardResponse asOfNov = fetchDashboard(
                propAlpha.getId(), token,
                String.format("preset=CUSTOM&from=%s&to=%s&asOf=%s", novDate.withDayOfMonth(1), novDate.withDayOfMonth(novDate.lengthOfMonth()), novDate.plusDays(5))
        );
        assertThat(asOfNov.getAsOfBalances().getCash()).isEqualByComparingTo("5600.00");
        assertThat(asOfNov.getAsOfBalances().getUnappliedGuestAdvances()).isEqualByComparingTo("600.00");
        assertThat(asOfNov.getAsOfBalances().getEquityAccountsBalance()).isEqualByComparingTo("5000.00");
        assertThat(asOfNov.getPeriodMetrics().getNetAccountingProfit()).isEqualByComparingTo("0.00");
        assertThat(asOfNov.getReconciliation().isUnappliedAdvancesSubledgerReconciled()).isTrue();
        assertThat(asOfNov.getReconciliation().isBalanceSheetBalanced()).isTrue();

        // As-of Today (after Dec reversal + inactive 4200 revenue): Cash = 5000 + 750 = 5750, Unapplied Advances = 0, Total Rev = 750
        FinanceDashboardResponse asOfToday = fetchDashboard(propAlpha.getId(), token, "preset=THIS_MONTH");
        assertThat(asOfToday.getPeriodMetrics().getRoomRevenue()).isEqualByComparingTo("0.00");
        assertThat(asOfToday.getPeriodMetrics().getTotalOperatingRevenue()).isEqualByComparingTo("750.00");
        assertThat(asOfToday.getAsOfBalances().getCash()).isEqualByComparingTo("5750.00");
        assertThat(asOfToday.getAsOfBalances().getUnappliedGuestAdvances()).isEqualByComparingTo("0.00");
        assertThat(asOfToday.getReconciliation().isUnappliedAdvancesSubledgerReconciled()).isTrue();
        assertThat(asOfToday.getReconciliation().isBalanceSheetBalanced()).isTrue();

        // 4. Subledger mismatch detection: direct ADJUSTMENT postings to 1100 (+250) and 2100 (+150) without V16/V17 rows
        postManualJournalWithType(propAlpha.getId(), "JE-ADJ-AR-19C", propertyToday, "ADJUSTMENT", "1100", "4000", new BigDecimal("250.00"));
        postManualJournalWithType(propAlpha.getId(), "JE-ADJ-ADV-19C", propertyToday, "ADJUSTMENT", "1010", "2100", new BigDecimal("150.00"));

        FinanceDashboardResponse mismatchResp = fetchDashboard(propAlpha.getId(), token, "preset=THIS_MONTH");
        assertThat(mismatchResp.getReconciliation().isTrialBalanceBalanced()).isTrue();
        assertThat(mismatchResp.getReconciliation().isBalanceSheetBalanced()).isTrue();
        assertThat(mismatchResp.getReconciliation().isGuestArSubledgerReconciled()).isFalse();
        assertThat(mismatchResp.getReconciliation().getGuestArSubledgerDifference()).isEqualByComparingTo("250.00");
        assertThat(mismatchResp.getReconciliation().isUnappliedAdvancesSubledgerReconciled()).isFalse();
        assertThat(mismatchResp.getReconciliation().getUnappliedAdvancesSubledgerDifference()).isEqualByComparingTo("150.00");

        // 5. Duplicated required standard_mapping_code on propBeta -> 400 Ambiguous
        adminJdbcTemplate.update(
                "INSERT INTO finance_accounts (property_id, account_code, account_name, account_type, account_category, normal_balance, is_contra, standard_mapping_code, is_system_account) " +
                        "VALUES (?, '1015', 'Petty Cash Duplicate', 'ASSET', 'CASH_AND_EQUIVALENTS', 'DEBIT', FALSE, 'USALI_CASH', FALSE)",
                propBeta.getId()
        );
        mockMvc.perform(get("/api/v1/properties/{id}/finance/dashboard", propBeta.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantBetaId, "betaacc" + TEST_DOMAIN)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Ambiguous finance account mapping")));
    }

    private FinanceDashboardResponse fetchDashboard(UUID propertyId, String token, String query) throws Exception {
        String url = "/api/v1/properties/" + propertyId + "/finance/dashboard" + (query != null ? "?" + query : "");
        MvcResult result = mockMvc.perform(get(url).header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), FinanceDashboardResponse.class);
    }

    private UUID postManualJournal(
            UUID propertyId, String entryNumber, LocalDate accountingDate,
            String debitAccountCode, String creditAccountCode, BigDecimal amount
    ) {
        return postManualJournalWithType(propertyId, entryNumber, accountingDate, "STANDARD", debitAccountCode, creditAccountCode, amount);
    }

    private UUID postManualJournalWithType(
            UUID propertyId, String entryNumber, LocalDate accountingDate, String entryType,
            String debitAccountCode, String creditAccountCode, BigDecimal amount
    ) {
        UUID periodId = resolvePeriodId(propertyId, accountingDate);
        UUID debitAccId = resolveAccountId(propertyId, debitAccountCode);
        UUID creditAccId = resolveAccountId(propertyId, creditAccountCode);
        UUID entryId = UUID.randomUUID();

        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, created_by) " +
                        "VALUES (?, ?, ?, ?, ?, ?, ?, 'DRAFT', 'INR', 'Test manual entry', 'test-admin')",
                entryId, propertyId, periodId, entryNumber, Date.valueOf(accountingDate), Date.valueOf(accountingDate), entryType
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount) VALUES (?, ?, ?, 1, ?, 0.00)",
                propertyId, entryId, debitAccId, amount
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount) VALUES (?, ?, ?, 2, 0.00, ?)",
                propertyId, entryId, creditAccId, amount
        );
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + entryId + "'::UUID, 'test-admin')");
        return entryId;
    }

    private void postDraftJournal(
            UUID propertyId, String entryNumber, LocalDate accountingDate,
            String debitAccountCode, String creditAccountCode, BigDecimal amount
    ) {
        UUID periodId = resolvePeriodId(propertyId, accountingDate);
        UUID debitAccId = resolveAccountId(propertyId, debitAccountCode);
        UUID creditAccId = resolveAccountId(propertyId, creditAccountCode);
        UUID entryId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, total_amount, created_by) " +
                        "VALUES (?, ?, ?, ?, ?, ?, 'STANDARD', 'DRAFT', 'INR', 'Unposted draft', 0.00, 'test-admin')",
                entryId, propertyId, periodId, entryNumber, Date.valueOf(accountingDate), Date.valueOf(accountingDate)
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount) VALUES (?, ?, ?, 1, ?, 0.00)",
                propertyId, entryId, debitAccId, amount
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount) VALUES (?, ?, ?, 2, 0.00, ?)",
                propertyId, entryId, creditAccId, amount
        );
    }

    private void reverseJournal(UUID propertyId, UUID originalEntryId, LocalDate reversalDate, String reversalNumber) {
        UUID revPeriodId = resolvePeriodId(propertyId, reversalDate);
        adminJdbcTemplate.queryForObject(
                "SELECT fn_reverse_journal_entry(?, ?, ?, ?, 'Test reversal', 'test-admin', ?)",
                UUID.class,
                originalEntryId, Date.valueOf(reversalDate), revPeriodId, reversalNumber, Date.valueOf(reversalDate)
        );
    }

    private void closeAndLockPeriodForDate(UUID propertyId, LocalDate date) {
        UUID targetPeriodId = resolvePeriodId(propertyId, date);
        var periodIds = adminJdbcTemplate.queryForList(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND status = 'OPEN' AND start_date <= ? ORDER BY start_date ASC",
                UUID.class, propertyId, Date.valueOf(date)
        );
        for (UUID pid : periodIds) {
            adminJdbcTemplate.update(
                    "UPDATE finance_accounting_periods SET status = 'CLOSED', closed_at = CURRENT_TIMESTAMP, closed_by = 'test-admin' WHERE id = ?",
                    pid
            );
        }
        adminJdbcTemplate.update(
                "UPDATE finance_accounting_periods SET status = 'LOCKED' WHERE id = ?",
                targetPeriodId
        );
    }

    private void ensureAccountingPeriodsCover(UUID propertyId, LocalDate startMonth, LocalDate endMonth) {
        LocalDate cursor = startMonth.withDayOfMonth(1);
        int periodNum = 10;
        while (!cursor.isAfter(endMonth.withDayOfMonth(1))) {
            LocalDate pEnd = cursor.withDayOfMonth(cursor.lengthOfMonth());
            Integer existing = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM finance_accounting_periods WHERE property_id = ? AND ? BETWEEN start_date AND end_date",
                    Integer.class, propertyId, Date.valueOf(cursor)
            );
            if (existing != null && existing == 0) {
                adminJdbcTemplate.update(
                        "INSERT INTO finance_accounting_periods (property_id, period_name, fiscal_year, period_number, start_date, end_date, status) VALUES (?, ?, ?, ?, ?, ?, 'OPEN')",
                        propertyId, cursor.getYear() + "-" + String.format("%02d", cursor.getMonthValue()),
                        cursor.getYear(), periodNum++, Date.valueOf(cursor), Date.valueOf(pEnd)
                );
            }
            cursor = cursor.plusMonths(1);
        }
    }

    private UUID resolvePeriodId(UUID propertyId, LocalDate date) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND ? BETWEEN start_date AND end_date",
                UUID.class, propertyId, Date.valueOf(date)
        );
    }

    private UUID resolveAccountId(UUID propertyId, String accountCode) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = ?",
                UUID.class, propertyId, accountCode
        );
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
                "INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, created_at, updated_at) VALUES (?, ?, ?, 'Super', 'Admin', '+919800000099', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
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
                "INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, created_at, updated_at) VALUES (?, ?, ?, 'Test', 'Staff', '+919800000098', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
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
                    "DELETE FROM guest_ar_collections WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM guest_deposit_applications WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM guest_advance_receipts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM guest_earned_accommodation_charges WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM guest_folio_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM guest_folio_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM guest_folios WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM supplier_bill_payments WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM operating_expenses WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM finance_vendors WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM fixed_asset_depreciation_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM property_depreciation_policies WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM fixed_assets WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM property_asset_policies WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM owner_capital_contributions WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM property_owners WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM api_idempotency_keys WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM room_assignments WHERE room_id IN (SELECT id FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA'))); " +
                    "DELETE FROM reservation_rooms WHERE reservation_id IN (SELECT id FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA'))); " +
                    "DELETE FROM reservations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM guest_property_associations WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM rooms WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM room_types WHERE property_id IN (SELECT id FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('FIN_ALPHA', 'FIN_BETA'); " +
                    "DELETE FROM guests WHERE email IN ('alpha@test-19b.com');"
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
