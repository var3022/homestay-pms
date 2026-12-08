package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceBankAccountCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankAccountStatusUpdateRequest;
import com.homestay.pms_backend.dto.response.FinanceAccountBookResponse;
import com.homestay.pms_backend.dto.response.FinanceBankAccountResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.BankAccountType;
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
import org.springframework.dao.DataAccessException;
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
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
@DisplayName("Step 3.4.3.13B.22B: Property Bank Account Foundation Integration Tests")
class FinanceBankAccountIntegrationTest {

    private static final String TEST_DOMAIN = "@test-22b-bank.com";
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
        propAlpha = createProperty("BA_ALPHA", "La Vivante Bank Foundation Alpha");
        propBeta = createProperty("BA_BETA", "La Vivante Bank Foundation Beta");

        LocalDate cutoverStart = propertyToday.minusMonths(2).withDayOfMonth(1);
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propAlpha.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propBeta.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");

        ensureAccountingPeriodsCover(propAlpha.getId(), cutoverStart, propertyToday.plusMonths(1));
        ensureAccountingPeriodsCover(propBeta.getId(), cutoverStart, propertyToday.plusMonths(1));

        superAdminId = createGlobalSuperAdmin("superadmin" + TEST_DOMAIN);
        propAdminAlphaId = createPropertyStaff("propadmin" + TEST_DOMAIN, propAlpha.getId(), StaffRole.PROPERTY_ADMIN);
        accountantAlphaId = createPropertyStaff("accountant" + TEST_DOMAIN, propAlpha.getId(), StaffRole.ACCOUNTANT);
        receptionistAlphaId = createPropertyStaff("recep" + TEST_DOMAIN, propAlpha.getId(), StaffRole.RECEPTIONIST);
        viewerAlphaId = createPropertyStaff("viewer" + TEST_DOMAIN, propAlpha.getId(), StaffRole.VIEWER);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    void registerReadDeactivateReactivateAndPreserveExistingBooks() throws Exception {
        UUID glBankAlpha = findAccountId(propAlpha.getId(), "1020");
        UUID glCashAlpha = findAccountId(propAlpha.getId(), "1010");
        UUID glClearingAlpha = findAccountId(propAlpha.getId(), "1030");
        UUID glBankBeta = findAccountId(propBeta.getId(), "1020");

        // Post one cash and one bank journal before bank registration to verify zero ledger mutation
        seedSampleJournal(propAlpha.getId(), propertyToday, glBankAlpha, "50000.00");
        seedSampleJournal(propAlpha.getId(), propertyToday, glCashAlpha, "12000.00");
        Integer journalCountBefore = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class, propAlpha.getId()
        );
        FinanceAccountBookResponse bankbookBefore = fetchBook(propAlpha.getId(), "bankbook");
        FinanceAccountBookResponse cashbookBefore = fetchBook(propAlpha.getId(), "cashbook");

        String baseUrl = "/api/v1/properties/" + propAlpha.getId() + "/finance/reconciliation/bank-accounts";

        // 1. Valid registration on GL 1020
        FinanceBankAccountCreateRequest req = new FinanceBankAccountCreateRequest();
        req.setGlAccountId(glBankAlpha);
        req.setAccountLabel("HDFC Operating Main");
        req.setBankName("HDFC Bank");
        req.setAccountHolderName("La Vivante Homestay LLP");
        req.setMaskedAccountNumber("XXXX4821");
        req.setIfscOrBranchCode("HDFC0001234");
        req.setAccountType(BankAccountType.CURRENT);
        req.setCurrency("INR");

        MvcResult createRes = mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();

        FinanceBankAccountResponse created = objectMapper.readValue(
                createRes.getResponse().getContentAsString(), FinanceBankAccountResponse.class
        );
        assertThat(created.getId()).isNotNull();
        assertThat(created.getPropertyId()).isEqualTo(propAlpha.getId());
        assertThat(created.getGlAccountId()).isEqualTo(glBankAlpha);
        assertThat(created.getGlAccountCode()).isEqualTo("1020");
        assertThat(created.getStandardMappingCode()).isEqualTo("USALI_BANK_MAIN");
        assertThat(created.getAccountLabel()).isEqualTo("HDFC Operating Main");
        assertThat(created.getMaskedAccountNumber()).isEqualTo("XXXX4821");
        assertThat(created.getAccountType()).isEqualTo(BankAccountType.CURRENT);
        assertThat(created.getCurrency()).isEqualTo("INR");
        assertThat(created.getOpeningReconciliationBalance()).isNull();
        assertThat(created.getOpeningReconciliationDate()).isNull();
        assertThat(created.isActive()).isTrue();
        assertThat(created.getDeactivatedAt()).isNull();

        // 2. Duplicate GL mapping rejected (409)
        FinanceBankAccountCreateRequest dupGlReq = new FinanceBankAccountCreateRequest();
        dupGlReq.setGlAccountId(glBankAlpha);
        dupGlReq.setAccountLabel("Second Label Same GL");
        dupGlReq.setBankName("ICICI Bank");
        dupGlReq.setAccountType(BankAccountType.SAVINGS);
        mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dupGlReq)))
                .andExpect(status().isConflict());

        // 3. Deactivate -> readback preserves historical metadata -> duplicate GL still rejected -> reactivate
        FinanceBankAccountStatusUpdateRequest deactivateReq = new FinanceBankAccountStatusUpdateRequest();
        deactivateReq.setActive(false);
        MvcResult deactRes = mockMvc.perform(patch(baseUrl + "/" + created.getId() + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(deactivateReq)))
                .andExpect(status().isOk())
                .andReturn();
        FinanceBankAccountResponse deactivated = objectMapper.readValue(
                deactRes.getResponse().getContentAsString(), FinanceBankAccountResponse.class
        );
        assertThat(deactivated.isActive()).isFalse();
        assertThat(deactivated.getDeactivatedAt()).isNotNull();

        // Historical inactive metadata still readable via list & get by ID
        mockMvc.perform(get(baseUrl + "/" + created.getId())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN)))
                .andExpect(status().isOk());

        // Duplicate GL mapping rejected even after deactivation
        mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dupGlReq)))
                .andExpect(status().isConflict());

        // Reactivate
        FinanceBankAccountStatusUpdateRequest reactivateReq = new FinanceBankAccountStatusUpdateRequest();
        reactivateReq.setActive(true);
        MvcResult reactRes = mockMvc.perform(patch(baseUrl + "/" + created.getId() + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(superAdminId, "superadmin" + TEST_DOMAIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(reactivateReq)))
                .andExpect(status().isOk())
                .andReturn();
        FinanceBankAccountResponse reactivated = objectMapper.readValue(
                reactRes.getResponse().getContentAsString(), FinanceBankAccountResponse.class
        );
        assertThat(reactivated.isActive()).isTrue();
        assertThat(reactivated.getDeactivatedAt()).isNull();

        // 4. Reject CASH 1010, CLEARING 1030, Cross-property GL, Unknown GL, Unmasked number, Invalid accountType
        for (UUID badGl : List.of(glCashAlpha, glClearingAlpha, glBankBeta, UUID.randomUUID())) {
            FinanceBankAccountCreateRequest badReq = new FinanceBankAccountCreateRequest();
            badReq.setGlAccountId(badGl);
            badReq.setAccountLabel("Invalid GL " + badGl.toString().substring(0, 6));
            badReq.setBankName("Test Bank");
            badReq.setAccountType(BankAccountType.CURRENT);
            mockMvc.perform(post(baseUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(badReq)))
                    .andExpect(status().isBadRequest());
        }

        // Reject unmasked raw account number (both continuous and hyphen-formatted)
        for (String unsafeAccountNumber : List.of("50200012345678", "5020-0012-3456-78")) {
            String rawAccountJson = """
                    {
                      "glAccountId": "%s",
                      "accountLabel": "Raw Number Test",
                      "bankName": "HDFC Bank",
                      "maskedAccountNumber": "%s",
                      "accountType": "CURRENT"
                    }
                    """.formatted(glBankAlpha, unsafeAccountNumber);
            mockMvc.perform(post(baseUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(rawAccountJson))
                    .andExpect(status().isBadRequest());
        }

        // Reject invalid accountType
        String invalidTypeJson = """
                {
                  "glAccountId": "%s",
                  "accountLabel": "Invalid Type Test",
                  "bankName": "HDFC Bank",
                  "accountType": "CRYPTO_WALLET"
                }
                """.formatted(glBankAlpha);
        mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalidTypeJson))
                .andExpect(status().isBadRequest());

        // 5. Verify zero journal creation and zero change to Cashbook/Bankbook balances
        Integer journalCountAfter = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class, propAlpha.getId()
        );
        assertThat(journalCountAfter).isEqualTo(journalCountBefore);
        FinanceAccountBookResponse bankbookAfter = fetchBook(propAlpha.getId(), "bankbook");
        FinanceAccountBookResponse cashbookAfter = fetchBook(propAlpha.getId(), "cashbook");
        assertThat(bankbookAfter.getSummary().getClosingBalance()).isEqualByComparingTo(bankbookBefore.getSummary().getClosingBalance());
        assertThat(cashbookAfter.getSummary().getClosingBalance()).isEqualByComparingTo(cashbookBefore.getSummary().getClosingBalance());
        assertThat(bankbookAfter.getSummary().getClosingBalance()).isEqualByComparingTo(new BigDecimal("50000.00"));
        assertThat(cashbookAfter.getSummary().getClosingBalance()).isEqualByComparingTo(new BigDecimal("12000.00"));
    }

    @Test
    void concurrentDuplicateRegistrationAllowsSingleWinner() throws Exception {
        UUID glBankBeta = findAccountId(propBeta.getId(), "1020");
        String betaUrl = "/api/v1/properties/" + propBeta.getId() + "/finance/reconciliation/bank-accounts";
        String superToken = tokenFor(superAdminId, "superadmin" + TEST_DOMAIN);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();

        for (int i = 0; i < 2; i++) {
            final int idx = i;
            Callable<Integer> task = () -> {
                FinanceBankAccountCreateRequest req = new FinanceBankAccountCreateRequest();
                req.setGlAccountId(glBankBeta);
                req.setAccountLabel("Concurrent Bank " + idx);
                req.setBankName("Axis Bank");
                req.setAccountType(BankAccountType.OD_CC);
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post(betaUrl)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                        .andReturn()
                        .getResponse()
                        .getStatus();
            };
            futures.add(pool.submit(task));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get(15, TimeUnit.SECONDS));
        }
        pool.shutdownNow();

        assertThat(statuses).containsExactlyInAnyOrder(201, 409);
    }

    @Test
    void rbacAndDatabaseTriggersEnforceStrictIsolation() throws Exception {
        UUID glBankAlpha = findAccountId(propAlpha.getId(), "1020");
        UUID glCashAlpha = findAccountId(propAlpha.getId(), "1010");
        UUID glClearingAlpha = findAccountId(propAlpha.getId(), "1030");
        UUID glBankBeta = findAccountId(propBeta.getId(), "1020");

        String alphaUrl = "/api/v1/properties/" + propAlpha.getId() + "/finance/reconciliation/bank-accounts";
        String betaUrl = "/api/v1/properties/" + propBeta.getId() + "/finance/reconciliation/bank-accounts";

        // Unauthenticated -> 401
        mockMvc.perform(get(alphaUrl)).andExpect(status().isUnauthorized());

        // RECEPTIONIST and VIEWER -> 403 on READ and MANAGE
        for (String tok : List.of(
                tokenFor(receptionistAlphaId, "recep" + TEST_DOMAIN),
                tokenFor(viewerAlphaId, "viewer" + TEST_DOMAIN)
        )) {
            mockMvc.perform(get(alphaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + tok))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(alphaUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"glAccountId\":\"" + glBankAlpha + "\",\"accountLabel\":\"X\",\"bankName\":\"B\",\"accountType\":\"CURRENT\"}"))
                    .andExpect(status().isForbidden());
        }

        // ACCOUNTANT -> 200 on READ, 403 on MANAGE
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        mockMvc.perform(get(alphaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());
        mockMvc.perform(post(alphaUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"glAccountId\":\"" + glBankAlpha + "\",\"accountLabel\":\"X\",\"bankName\":\"B\",\"accountType\":\"CURRENT\"}"))
                .andExpect(status().isForbidden());

        // Cross-property -> 404
        mockMvc.perform(get(betaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isNotFound());
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        mockMvc.perform(get(betaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());

        // Direct SQL constraint & trigger enforcement
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_accounts (property_id, gl_account_id, account_label, bank_name, account_type, currency, created_by) VALUES (?, ?, 'SQL Cash', 'Bank', 'CURRENT', 'INR', 'sql-test')",
                propAlpha.getId(), glCashAlpha
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_accounts (property_id, gl_account_id, account_label, bank_name, account_type, currency, created_by) VALUES (?, ?, 'SQL Clearing', 'Bank', 'CURRENT', 'INR', 'sql-test')",
                propAlpha.getId(), glClearingAlpha
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_accounts (property_id, gl_account_id, account_label, bank_name, account_type, currency, created_by) VALUES (?, ?, 'SQL Cross Prop', 'Bank', 'CURRENT', 'INR', 'sql-test')",
                propAlpha.getId(), glBankBeta
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_accounts (property_id, gl_account_id, account_label, bank_name, masked_account_number, account_type, currency, created_by) VALUES (?, ?, 'SQL Raw Num', 'Bank', '123456789012', 'CURRENT', 'INR', 'sql-test')",
                propAlpha.getId(), glBankAlpha
        )).isInstanceOf(DataAccessException.class);

        // Insert valid row via SQL, verify gl_account_id update is blocked by trigger
        UUID sqlId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO finance_bank_accounts (id, property_id, gl_account_id, account_label, bank_name, account_type, currency, created_by) VALUES (?, ?, ?, 'SQL Valid', 'HDFC', 'SAVINGS', 'INR', 'sql-test')",
                sqlId, propAlpha.getId(), glBankAlpha
        );
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "UPDATE finance_bank_accounts SET gl_account_id = ? WHERE id = ?",
                glCashAlpha, sqlId
        )).isInstanceOf(DataAccessException.class);

        // Hyphenated full account number and unpaired opening reconciliation balance rejected by SQL CHECK
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_accounts (property_id, gl_account_id, account_label, bank_name, masked_account_number, account_type, currency, created_by) VALUES (?, ?, 'SQL Hyphen Raw', 'Bank', '5020-0012-3456-78', 'CURRENT', 'INR', 'sql-test')",
                propAlpha.getId(), glBankAlpha
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "UPDATE finance_bank_accounts SET opening_reconciliation_balance = 100.00 WHERE id = ?",
                sqlId
        )).isInstanceOf(DataAccessException.class);

        // Inactive GL account blocks reactivation at both API and SQL trigger levels, while deactivation remains allowed
        adminJdbcTemplate.update("UPDATE finance_bank_accounts SET is_active = FALSE, deactivated_at = CURRENT_TIMESTAMP WHERE id = ?", sqlId);
        adminJdbcTemplate.update("UPDATE finance_accounts SET is_active = FALSE WHERE id = ?", glBankAlpha);

        mockMvc.perform(patch(alphaUrl + "/" + sqlId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"active\":true}"))
                .andExpect(status().isBadRequest());

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "UPDATE finance_bank_accounts SET is_active = TRUE, deactivated_at = NULL WHERE id = ?",
                sqlId
        )).isInstanceOf(DataAccessException.class);

        // Verify inactive GL account also blocks new bank registration
        adminJdbcTemplate.update("DELETE FROM finance_bank_accounts WHERE id = ?", sqlId);
        mockMvc.perform(post(alphaUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"glAccountId\":\"" + glBankAlpha + "\",\"accountLabel\":\"Inactive GL\",\"bankName\":\"HDFC\",\"accountType\":\"CURRENT\"}"))
                .andExpect(status().isBadRequest());
    }

    private FinanceAccountBookResponse fetchBook(UUID propertyId, String book) throws Exception {
        String url = "/api/v1/properties/" + propertyId + "/finance/" + book + "?from=" + propertyToday.withDayOfMonth(1) + "&to=" + propertyToday;
        MvcResult res = mockMvc.perform(get(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN)))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), FinanceAccountBookResponse.class);
    }

    private void seedSampleJournal(UUID propertyId, LocalDate date, UUID debitAssetId, String amount) {
        UUID revId = findAccountId(propertyId, "4000");
        UUID periodId = adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND ? BETWEEN start_date AND end_date",
                UUID.class, propertyId, Date.valueOf(date)
        );
        UUID entryId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, created_by) VALUES (?, ?, ?, ?, ?, ?, 'STANDARD', 'DRAFT', 'INR', 'Test Seed', 'test')",
                entryId, propertyId, periodId, "JE-22B-" + entryId.toString().substring(0, 8), Date.valueOf(date), Date.valueOf(date)
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, 1, ?::NUMERIC, 0.00, 'Dr')",
                propertyId, entryId, debitAssetId, amount
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, 2, 0.00, ?::NUMERIC, 'Cr')",
                propertyId, entryId, revId, amount
        );
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + entryId + "'::UUID, 'test')");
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
        p.setAddressLine1("123 Bank Foundation Rd");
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
                    "DELETE FROM finance_bank_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BA_ALPHA', 'BA_BETA')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BA_ALPHA', 'BA_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BA_ALPHA', 'BA_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BA_ALPHA', 'BA_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BA_ALPHA', 'BA_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BA_ALPHA', 'BA_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('BA_ALPHA', 'BA_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('BA_ALPHA', 'BA_BETA');"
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
