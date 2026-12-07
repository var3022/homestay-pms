package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.response.FinanceAccountBookResponse;
import com.homestay.pms_backend.dto.response.FinanceDashboardResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.repository.PropertyRepository;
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
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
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
@DisplayName("Step 3.4.3.13B.21B: Read-Only Cashbook and Bankbook Integration Tests")
class FinanceAccountBookIntegrationTest {

    private static final String TEST_DOMAIN = "@test-21b-book.com";
    private static final String VALID_BCRYPT_HASH =
            "$2a$12$e80yq7KjVpEw3W6xK9qXxeQjJcM1q4RkQ9aVbY2vK8n1o2p3q4r5s";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private AccessTokenService accessTokenService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PropertyRepository propertyRepository;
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
        propAlpha = createProperty("BK_ALPHA", "La Vivante Book Test");
        propBeta = createProperty("BK_BETA", "Other Property Book Test");

        LocalDate cutoverStart = propertyToday.minusMonths(3).withDayOfMonth(1);
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propAlpha.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propBeta.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");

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
    void zeroActivityAuthorizationValidationAndMappingFailures() throws Exception {
        LocalDate from = propertyToday.withDayOfMonth(1);
        LocalDate to = propertyToday;

        for (String endpoint : List.of("cashbook", "bankbook")) {
            FinanceAccountBookResponse empty = fetchBook(
                    propAlpha.getId(), endpoint, accountantAlphaId, "accountant" + TEST_DOMAIN, from, to, 0, 50
            );
            assertThat(empty.getMetadata().getPropertyId()).isEqualTo(propAlpha.getId());
            assertThat(empty.getMetadata().getCurrency()).isEqualTo("INR");
            assertThat(empty.getMetadata().getPropertyTimezone()).isEqualTo("Asia/Kolkata");
            assertThat(empty.getMetadata().getBookType()).isEqualTo("cashbook".equals(endpoint) ? "CASH" : "BANK");
            assertThat(empty.getMetadata().getAccountCode()).isEqualTo("cashbook".equals(endpoint) ? "1010" : "1020");
            assertThat(empty.getSummary().getOpeningBalance()).isEqualByComparingTo("0.00");
            assertThat(empty.getSummary().getPeriodDebitTotal()).isEqualByComparingTo("0.00");
            assertThat(empty.getSummary().getPeriodCreditTotal()).isEqualByComparingTo("0.00");
            assertThat(empty.getSummary().getPeriodNetMovement()).isEqualByComparingTo("0.00");
            assertThat(empty.getSummary().getClosingBalance()).isEqualByComparingTo("0.00");
            assertThat(empty.getTotalElements()).isZero();
            assertThat(empty.getTotalPages()).isZero();
            assertThat(empty.getMovements()).isEmpty();

            String url = "/api/v1/properties/" + propAlpha.getId() + "/finance/" + endpoint + "?from=" + from + "&to=" + to;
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

            String token = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
            mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/" + endpoint)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/" + endpoint + "?from=2026-12-10&to=2026-12-01")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/" + endpoint + "?from=2020-01-01&to=2026-12-01")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/" + endpoint + "?from=" + from + "&to=" + to + "&page=-1")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/" + endpoint + "?from=" + from + "&to=" + to + "&size=0")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isBadRequest());
            mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId() + "/finance/" + endpoint + "?from=" + from + "&to=" + to + "&size=101")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + token))
                    .andExpect(status().isBadRequest());
        }

        // Duplicate USALI_BANK_MAIN mapping on propBeta -> 400
        adminJdbcTemplate.update(
                "INSERT INTO finance_accounts (property_id, account_code, account_name, account_type, account_category, normal_balance, is_contra, standard_mapping_code, is_system_account) " +
                        "VALUES (?, '1025', 'Second Bank', 'ASSET', 'BANK', 'DEBIT', FALSE, 'USALI_BANK_MAIN', FALSE)",
                propBeta.getId()
        );
        mockMvc.perform(get("/api/v1/properties/" + propBeta.getId() + "/finance/bankbook?from=" + from + "&to=" + to)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantBetaId, "accountant.beta" + TEST_DOMAIN)))
                .andExpect(status().isBadRequest());

        // Missing USALI_CASH mapping on propBeta -> 400
        adminJdbcTemplate.update(
                "UPDATE finance_accounts SET standard_mapping_code = NULL WHERE property_id = ? AND account_code = '1010'",
                propBeta.getId()
        );
        mockMvc.perform(get("/api/v1/properties/" + propBeta.getId() + "/finance/cashbook?from=" + from + "&to=" + to)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantBetaId, "accountant.beta" + TEST_DOMAIN)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void multiPageRunningBalanceContinuityMultiLineOrderingClearingExclusionAndDashboardReconciliation() throws Exception {
        LocalDate openDate = propertyToday.minusDays(10);
        LocalDate d1 = propertyToday.minusDays(2);
        LocalDate d2 = propertyToday.minusDays(1);
        LocalDate d3 = propertyToday;

        UUID cashAcct = findAccountId(propAlpha.getId(), "1010");
        UUID bankAcct = findAccountId(propAlpha.getId(), "1020");
        UUID clearingAcct = findAccountId(propAlpha.getId(), "1030");
        UUID equityAcct = findAccountId(propAlpha.getId(), "3010");
        UUID revAcct = findAccountId(propAlpha.getId(), "4000");
        UUID expAcct = findAccountId(propAlpha.getId(), "5100");

        // Opening cash +500.00, Opening bank +1000.00 before d1
        postManualJournal(propAlpha.getId(), openDate, "JE-BK-001", "POSTED", "STANDARD",
                cashAcct, equityAcct, new BigDecimal("500.00"), "Opening cash capital");
        postManualJournal(propAlpha.getId(), openDate, "JE-BK-002", "POSTED", "STANDARD",
                bankAcct, equityAcct, new BigDecimal("1000.00"), "Opening bank capital");

        // 5 Cashbook movements across d1..d3 (including a multi-line journal on 1010 and same-day ordering)
        postManualJournal(propAlpha.getId(), d1, "JE-BK-003", "POSTED", "STANDARD",
                cashAcct, revAcct, new BigDecimal("1200.00"), "Cash room receipt 1");
        postManualJournal(propAlpha.getId(), d1, "JE-BK-004", "POSTED", "STANDARD",
                expAcct, cashAcct, new BigDecimal("300.00"), "Cash utility payment");
        postMultiLineCashJournal(propAlpha.getId(), d2, "JE-BK-005", cashAcct, revAcct,
                new BigDecimal("100.00"), new BigDecimal("250.00"));
        postManualJournal(propAlpha.getId(), d3, "JE-BK-006", "POSTED", "STANDARD",
                expAcct, cashAcct, new BigDecimal("2000.00"), "Large cash payout causing negative balance");

        // Bankbook movements + Clearing 1030 movement (must NOT appear in Bankbook) + DRAFT (excluded)
        postManualJournal(propAlpha.getId(), d1, "JE-BK-007", "POSTED", "STANDARD",
                bankAcct, revAcct, new BigDecimal("999999999.99"), "Large bank receipt");
        postManualJournal(propAlpha.getId(), d2, "JE-BK-008", "POSTED", "STANDARD",
                expAcct, bankAcct, new BigDecimal("1234.56"), "Bank utility payment");
        postManualJournal(propAlpha.getId(), d2, "JE-BK-009-CLR", "POSTED", "STANDARD",
                clearingAcct, revAcct, new BigDecimal("7777.00"), "Razorpay clearing entry");
        postManualJournal(propAlpha.getId(), d3, "JE-BK-010-DRAFT", "DRAFT", "STANDARD",
                cashAcct, revAcct, new BigDecimal("50000.00"), "Draft excluded");

        // Unrelated property Beta activity (must not leak)
        UUID betaCash = findAccountId(propBeta.getId(), "1010");
        UUID betaRev = findAccountId(propBeta.getId(), "4000");
        postManualJournal(propBeta.getId(), d1, "JE-BETA-CASH", "POSTED", "STANDARD",
                betaCash, betaRev, new BigDecimal("44444.00"), "Beta cash");

        // Mark 1010 inactive to verify inactive historical mapped accounts remain reportable
        adminJdbcTemplate.update("UPDATE finance_accounts SET is_active = FALSE WHERE id = ?", cashAcct);

        // Cashbook paginated size=2 across 5 lines (1200, -300, +100, +250, -2000)
        // Opening = 500 -> Running balances: 1700, 1400, 1500, 1750, -250
        FinanceAccountBookResponse p0 = fetchBook(
                propAlpha.getId(), "cashbook", accountantAlphaId, "accountant" + TEST_DOMAIN, d1, d3, 0, 2
        );
        FinanceAccountBookResponse p1 = fetchBook(
                propAlpha.getId(), "cashbook", accountantAlphaId, "accountant" + TEST_DOMAIN, d1, d3, 1, 2
        );
        FinanceAccountBookResponse p2 = fetchBook(
                propAlpha.getId(), "cashbook", accountantAlphaId, "accountant" + TEST_DOMAIN, d1, d3, 2, 2
        );

        assertThat(p0.getSummary().getOpeningBalance()).isEqualByComparingTo("500.00");
        assertThat(p0.getSummary().getPeriodDebitTotal()).isEqualByComparingTo("1550.00");
        assertThat(p0.getSummary().getPeriodCreditTotal()).isEqualByComparingTo("2300.00");
        assertThat(p0.getSummary().getPeriodNetMovement()).isEqualByComparingTo("-750.00");
        assertThat(p0.getSummary().getClosingBalance()).isEqualByComparingTo("-250.00");
        assertThat(p0.getTotalElements()).isEqualTo(5L);
        assertThat(p0.getTotalPages()).isEqualTo(3);
        assertThat(p0.isHasPrevious()).isFalse();
        assertThat(p0.isHasNext()).isTrue();

        assertThat(p0.getMovements()).hasSize(2);
        assertThat(p0.getMovements().get(0).getEntryNumber()).isEqualTo("JE-BK-003");
        assertThat(p0.getMovements().get(0).getRunningBalance()).isEqualByComparingTo("1700.00");
        assertThat(p0.getMovements().get(1).getEntryNumber()).isEqualTo("JE-BK-004");
        assertThat(p0.getMovements().get(1).getRunningBalance()).isEqualByComparingTo("1400.00");

        // Page 1 continues from 1400.00 (does NOT restart from 500.00) and shows both lines of JE-BK-005
        assertThat(p1.isHasPrevious()).isTrue();
        assertThat(p1.isHasNext()).isTrue();
        assertThat(p1.getMovements()).hasSize(2);
        assertThat(p1.getMovements().get(0).getEntryNumber()).isEqualTo("JE-BK-005");
        assertThat(p1.getMovements().get(0).getLineNumber()).isEqualTo(1);
        assertThat(p1.getMovements().get(0).getRunningBalance()).isEqualByComparingTo("1500.00");
        assertThat(p1.getMovements().get(1).getEntryNumber()).isEqualTo("JE-BK-005");
        assertThat(p1.getMovements().get(1).getLineNumber()).isEqualTo(2);
        assertThat(p1.getMovements().get(1).getRunningBalance()).isEqualByComparingTo("1750.00");

        // Page 2 ends at negative closing balance -250.00
        assertThat(p2.isHasPrevious()).isTrue();
        assertThat(p2.isHasNext()).isFalse();
        assertThat(p2.getMovements()).hasSize(1);
        assertThat(p2.getMovements().get(0).getSignedMovement()).isEqualByComparingTo("-2000.00");
        assertThat(p2.getMovements().get(0).getRunningBalance()).isEqualByComparingTo("-250.00");

        // Explicit page boundary splitting multi-line JE-BK-005 (size=3 puts line 1 on page 0 and line 2 on page 1)
        FinanceAccountBookResponse splitP0 = fetchBook(
                propAlpha.getId(), "cashbook", accountantAlphaId, "accountant" + TEST_DOMAIN, d1, d3, 0, 3
        );
        FinanceAccountBookResponse splitP1 = fetchBook(
                propAlpha.getId(), "cashbook", accountantAlphaId, "accountant" + TEST_DOMAIN, d1, d3, 1, 3
        );
        assertThat(splitP0.getMovements()).hasSize(3);
        assertThat(splitP0.getMovements().get(2).getEntryNumber()).isEqualTo("JE-BK-005");
        assertThat(splitP0.getMovements().get(2).getLineNumber()).isEqualTo(1);
        assertThat(splitP0.getMovements().get(2).getRunningBalance()).isEqualByComparingTo("1500.00");
        assertThat(splitP1.getMovements()).hasSize(2);
        assertThat(splitP1.getMovements().get(0).getEntryNumber()).isEqualTo("JE-BK-005");
        assertThat(splitP1.getMovements().get(0).getLineNumber()).isEqualTo(2);
        assertThat(splitP1.getMovements().get(0).getRunningBalance()).isEqualByComparingTo("1750.00");
        assertThat(splitP1.getMovements().get(1).getRunningBalance()).isEqualByComparingTo("-250.00");

        // Out-of-range and large valid page return coherent empty movements with intact summary
        for (int bigPage : List.of(99, 100_000_000)) {
            FinanceAccountBookResponse oor = fetchBook(
                    propAlpha.getId(), "cashbook", accountantAlphaId, "accountant" + TEST_DOMAIN, d1, d3, bigPage, 2
            );
            assertThat(oor.getMovements()).isEmpty();
            assertThat(oor.getTotalElements()).isEqualTo(5L);
            assertThat(oor.getTotalPages()).isEqualTo(3);
            assertThat(oor.isHasPrevious()).isTrue();
            assertThat(oor.isHasNext()).isFalse();
            assertThat(oor.getSummary().getClosingBalance()).isEqualByComparingTo("-250.00");
        }

        // Bankbook excludes 1030 clearing and handles large decimal 999999999.99
        FinanceAccountBookResponse bank = fetchBook(
                propAlpha.getId(), "bankbook", accountantAlphaId, "accountant" + TEST_DOMAIN, d1, d3, 0, 50
        );
        assertThat(bank.getSummary().getOpeningBalance()).isEqualByComparingTo("1000.00");
        assertThat(bank.getSummary().getPeriodDebitTotal()).isEqualByComparingTo("999999999.99");
        assertThat(bank.getSummary().getPeriodCreditTotal()).isEqualByComparingTo("1234.56");
        assertThat(bank.getSummary().getClosingBalance()).isEqualByComparingTo("999999765.43");
        assertThat(bank.getMovements()).hasSize(2);
        assertThat(bank.getMovements())
                .extracting(FinanceAccountBookResponse.MovementItem::getEntryNumber)
                .doesNotContain("JE-BK-009-CLR");

        // Zero-period activity with nonzero opening balance (e.g. d1-2..d1-1 after openDate)
        FinanceAccountBookResponse zeroPeriod = fetchBook(
                propAlpha.getId(), "cashbook", accountantAlphaId, "accountant" + TEST_DOMAIN, openDate.plusDays(1), openDate.plusDays(2), 0, 50
        );
        assertThat(zeroPeriod.getSummary().getOpeningBalance()).isEqualByComparingTo("500.00");
        assertThat(zeroPeriod.getSummary().getPeriodDebitTotal()).isEqualByComparingTo("0.00");
        assertThat(zeroPeriod.getSummary().getPeriodCreditTotal()).isEqualByComparingTo("0.00");
        assertThat(zeroPeriod.getSummary().getClosingBalance()).isEqualByComparingTo("500.00");
        assertThat(zeroPeriod.getMovements()).isEmpty();

        // Exact reconciliation with Finance Dashboard asOf=d3
        FinanceDashboardResponse dash = fetchDashboard(
                propAlpha.getId(), accountantAlphaId, "accountant" + TEST_DOMAIN, d1, d3
        );
        assertThat(p0.getSummary().getClosingBalance()).isEqualByComparingTo(dash.getAsOfBalances().getCash());
        assertThat(bank.getSummary().getClosingBalance()).isEqualByComparingTo(dash.getAsOfBalances().getBank());

        // Bankbook movements agree with journal-entry drill-down for accountCode=1020
        MvcResult jeBankRes = mockMvc.perform(get("/api/v1/properties/" + propAlpha.getId()
                        + "/finance/journal-entries?from=" + d1 + "&to=" + d3 + "&accountCode=1020")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN)))
                .andExpect(status().isOk())
                .andReturn();
        String jeBankJson = jeBankRes.getResponse().getContentAsString();
        assertThat(jeBankJson).contains("JE-BK-007", "JE-BK-008");
        assertThat(jeBankJson).doesNotContain("JE-BK-009-CLR");
    }

    @Test
    void crossPeriodReversalsPreserveOriginalAndReversalInOwnPeriods() throws Exception {
        LocalDate novDate = propertyToday.minusMonths(1).withDayOfMonth(15);
        LocalDate novStart = novDate.withDayOfMonth(1);
        LocalDate novEnd = novDate.withDayOfMonth(novDate.lengthOfMonth());
        LocalDate decDate = propertyToday;
        LocalDate decStart = decDate.withDayOfMonth(1);

        UUID bankAcct = findAccountId(propAlpha.getId(), "1020");
        UUID revAcct = findAccountId(propAlpha.getId(), "4000");

        UUID origNovId = postManualJournal(propAlpha.getId(), novDate, "JE-BK-NOV-1", "POSTED", "STANDARD",
                bankAcct, revAcct, new BigDecimal("2500.00"), "Nov bank receipt");
        UUID decPeriodId = findAccountingPeriodId(propAlpha.getId(), decDate);
        UUID revDecId = adminJdbcTemplate.queryForObject(
                "SELECT fn_reverse_journal_entry(?::UUID, ?::DATE, ?::UUID, ?, ?, ?, ?::DATE)",
                UUID.class,
                origNovId, decDate, decPeriodId, "JE-BK-REV-DEC", "Cross-period reversal", "admin", decDate
        );

        // November Bankbook retains +2500.00 on REVERSED original
        FinanceAccountBookResponse novBook = fetchBook(
                propAlpha.getId(), "bankbook", accountantAlphaId, "accountant" + TEST_DOMAIN, novStart, novEnd, 0, 50
        );
        assertThat(novBook.getSummary().getOpeningBalance()).isEqualByComparingTo("0.00");
        assertThat(novBook.getSummary().getClosingBalance()).isEqualByComparingTo("2500.00");
        assertThat(novBook.getMovements()).hasSize(1);
        assertThat(novBook.getMovements().get(0).getJournalEntryId()).isEqualTo(origNovId);
        assertThat(novBook.getMovements().get(0).getEntryStatus()).isEqualTo("REVERSED");
        assertThat(novBook.getMovements().get(0).getReversedByEntryId()).isEqualTo(revDecId);

        // December Bankbook starts at opening 2500.00, reverses -2500.00 -> closing 0.00
        FinanceAccountBookResponse decBook = fetchBook(
                propAlpha.getId(), "bankbook", accountantAlphaId, "accountant" + TEST_DOMAIN, decStart, decDate, 0, 50
        );
        assertThat(decBook.getSummary().getOpeningBalance()).isEqualByComparingTo("2500.00");
        assertThat(decBook.getSummary().getPeriodCreditTotal()).isEqualByComparingTo("2500.00");
        assertThat(decBook.getSummary().getClosingBalance()).isEqualByComparingTo("0.00");
        assertThat(decBook.getMovements()).hasSize(1);
        assertThat(decBook.getMovements().get(0).getJournalEntryId()).isEqualTo(revDecId);
        assertThat(decBook.getMovements().get(0).getEntryType()).isEqualTo("REVERSAL");
        assertThat(decBook.getMovements().get(0).getEntryStatus()).isEqualTo("POSTED");
        assertThat(decBook.getMovements().get(0).getReversalOfEntryId()).isEqualTo(origNovId);
        assertThat(decBook.getMovements().get(0).getRunningBalance()).isEqualByComparingTo("0.00");

        // Combined period nets to 0.00 across both movements
        FinanceAccountBookResponse combined = fetchBook(
                propAlpha.getId(), "bankbook", accountantAlphaId, "accountant" + TEST_DOMAIN, novStart, decDate, 0, 50
        );
        assertThat(combined.getSummary().getOpeningBalance()).isEqualByComparingTo("0.00");
        assertThat(combined.getSummary().getClosingBalance()).isEqualByComparingTo("0.00");
        assertThat(combined.getMovements()).hasSize(2);
        assertThat(combined.getMovements().get(0).getRunningBalance()).isEqualByComparingTo("2500.00");
        assertThat(combined.getMovements().get(1).getRunningBalance()).isEqualByComparingTo("0.00");
    }

    private FinanceAccountBookResponse fetchBook(
            UUID propertyId, String endpoint, UUID staffId, String email, LocalDate from, LocalDate to, int page, int size
    ) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/properties/" + propertyId + "/finance/" + endpoint
                        + "?from=" + from + "&to=" + to + "&page=" + page + "&size=" + size)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(staffId, email)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), FinanceAccountBookResponse.class);
    }

    private FinanceDashboardResponse fetchDashboard(UUID propertyId, UUID staffId, String email, LocalDate from, LocalDate to) throws Exception {
        MvcResult result = mockMvc.perform(get("/api/v1/properties/" + propertyId + "/finance/dashboard?preset=CUSTOM&from=" + from + "&to=" + to + "&asOf=" + to)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(staffId, email)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(result.getResponse().getContentAsString(), FinanceDashboardResponse.class);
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

    private void postMultiLineCashJournal(
            UUID propertyId, LocalDate accountingDate, String entryNumber, UUID cashAcct, UUID revAcct,
            BigDecimal part1, BigDecimal part2
    ) {
        UUID periodId = findAccountingPeriodId(propertyId, accountingDate);
        UUID entryId = UUID.randomUUID();
        BigDecimal total = part1.add(part2);
        adminJdbcTemplate.execute("ALTER TABLE finance_journal_entries DISABLE TRIGGER USER; ALTER TABLE finance_journal_lines DISABLE TRIGGER USER;");
        try {
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, total_amount, posted_at, posted_by, created_by) " +
                            "VALUES (?, ?, ?, ?, ?, ?, 'STANDARD', 'POSTED', 'INR', 'Split cash receipt', ?, CURRENT_TIMESTAMP, 'test', 'test')",
                    entryId, propertyId, periodId, entryNumber, Date.valueOf(accountingDate), Date.valueOf(accountingDate), total
            );
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, ?, 1, ?, 0.00, 'Cash part 1')",
                    UUID.randomUUID(), propertyId, entryId, cashAcct, part1
            );
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, ?, 2, ?, 0.00, 'Cash part 2')",
                    UUID.randomUUID(), propertyId, entryId, cashAcct, part2
            );
            adminJdbcTemplate.update(
                    "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, ?, 3, 0.00, ?, 'Revenue')",
                    UUID.randomUUID(), propertyId, entryId, revAcct, total
            );
        } finally {
            adminJdbcTemplate.execute("ALTER TABLE finance_journal_entries ENABLE TRIGGER USER; ALTER TABLE finance_journal_lines ENABLE TRIGGER USER;");
        }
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
        p.setAddressLine1("123 Book Road");
        p.setCity("Bengaluru");
        p.setState("Karnataka");
        p.setCountry("India");
        p.setTimezone("Asia/Kolkata");
        p.setActive(true);
        return propertyRepository.save(p);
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

    private void cleanupTestData() {
        if (adminJdbcTemplate == null) return;
        adminJdbcTemplate.execute(
                "ALTER TABLE staff_security_audit_events DISABLE TRIGGER USER; " +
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
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BK_ALPHA', 'BK_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BK_ALPHA', 'BK_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BK_ALPHA', 'BK_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BK_ALPHA', 'BK_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BK_ALPHA', 'BK_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BK_ALPHA', 'BK_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('BK_ALPHA', 'BK_BETA');"
            );
        } finally {
            adminJdbcTemplate.execute(
                    "ALTER TABLE staff_security_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_journal_lines ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_journal_entries ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_accounting_periods ENABLE TRIGGER USER; " +
                    "ALTER TABLE property_financial_settings ENABLE TRIGGER USER;"
            );
        }
    }
}
