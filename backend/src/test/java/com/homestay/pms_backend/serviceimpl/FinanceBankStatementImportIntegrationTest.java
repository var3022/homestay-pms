package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceBankAccountCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankAccountStatusUpdateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementLineRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementManualImportRequest;
import com.homestay.pms_backend.dto.response.FinanceAccountBookResponse;
import com.homestay.pms_backend.dto.response.FinanceBankAccountResponse;
import com.homestay.pms_backend.dto.response.FinanceBankStatementImportResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.BankAccountType;
import com.homestay.pms_backend.enums.StatementImportStatus;
import com.homestay.pms_backend.enums.StatementLineDirection;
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
import tools.jackson.databind.JsonNode;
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
@DisplayName("Step 3.4.3.13B.22C.2: V27 Bank Statement Import Foundation Integration Tests")
class FinanceBankStatementImportIntegrationTest {

    private static final String TEST_DOMAIN = "@test-22c2-stmt.com";
    private static final String VALID_BCRYPT_HASH =
            "$2a$12$e80yq7KjVpEw3W6xK9qXxeQjJcM1q4RkQ9aVbY2vK8n1o2p3q4r5s";

    @Autowired private WebApplicationContext webApplicationContext;
    @Autowired private AccessTokenService accessTokenService;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private PropertyRepository propertyRepository;
    @Autowired private Environment environment;

    private MockMvc mockMvc;
    private JdbcTemplate adminJdbcTemplate;
    private JdbcTemplate appJdbcTemplate;

    private Property propAlpha;
    private Property propBeta;
    private UUID superAdminId;
    private UUID propAdminAlphaId;
    private UUID accountantAlphaId;
    private UUID receptionistAlphaId;
    private UUID viewerAlphaId;
    private LocalDate propertyToday;

    private UUID bankAlphaId;
    private UUID bankBetaId;

    @BeforeEach
    void setUp() throws Exception {
        mockMvc = MockMvcBuilders.webAppContextSetup(webApplicationContext)
                .apply(springSecurity())
                .build();

        String dbUrl = environment.getProperty("spring.datasource.url");
        String adminPass = environment.getProperty("TEST_FLYWAY_PASSWORD");
        if (adminPass == null || adminPass.isBlank()) {
            adminPass = environment.getProperty("spring.flyway.password", "disposable_pass");
        }
        String appPass = environment.getProperty("spring.datasource.password", "disposable_pass");

        DriverManagerDataSource adminDs = new DriverManagerDataSource();
        adminDs.setDriverClassName("org.postgresql.Driver");
        adminDs.setUrl(dbUrl);
        adminDs.setUsername("pms_admin");
        adminDs.setPassword(adminPass);
        adminJdbcTemplate = new JdbcTemplate(adminDs);

        DriverManagerDataSource appDs = new DriverManagerDataSource();
        appDs.setDriverClassName("org.postgresql.Driver");
        appDs.setUrl(dbUrl);
        appDs.setUsername("pms_app");
        appDs.setPassword(appPass);
        appJdbcTemplate = new JdbcTemplate(appDs);

        cleanupTestData();

        propertyToday = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        propAlpha = createProperty("ST_ALPHA", "La Vivante Statement Alpha");
        propBeta = createProperty("ST_BETA", "La Vivante Statement Beta");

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

        bankAlphaId = registerBank(propAlpha.getId(), "HDFC Main Alpha", superAdminId, "superadmin" + TEST_DOMAIN);
        bankBetaId = registerBank(propBeta.getId(), "ICICI Main Beta", superAdminId, "superadmin" + TEST_DOMAIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    void manualImportLifecycleValidationImmutabilityAuditAndNoLedgerMutation() throws Exception {
        UUID glBankAlpha = findAccountId(propAlpha.getId(), "1020");
        seedSampleJournal(propAlpha.getId(), propertyToday, glBankAlpha, "50000.00");
        Integer journalsBefore = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class, propAlpha.getId()
        );
        FinanceAccountBookResponse bankbookBefore = fetchBook(propAlpha.getId(), "bankbook");
        FinanceAccountBookResponse cashbookBefore = fetchBook(propAlpha.getId(), "cashbook");

        String baseUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId + "/statement-imports";
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);

        LocalDate from = propertyToday.minusDays(5);
        LocalDate to = propertyToday;
        String fileSha = "a".repeat(64);

        // 1. Valid manual import with negative opening balance -> credit -> debit -> positive closing balance & running balances
        FinanceBankStatementManualImportRequest validReq = buildRequest(
                from, to, "INR", new BigDecimal("-1000.00"), new BigDecimal("2500.00"),
                "stmt-dec.csv", fileSha, false,
                List.of(
                        line(1, from.plusDays(1), StatementLineDirection.CREDIT, "4000.00", "NEFT-001", "Guest advance UPI/NEFT", "3000.00"),
                        line(2, from.plusDays(2), StatementLineDirection.DEBIT, "500.00", "CHG-001", "Bank service charge", "2500.00")
                )
        );

        MvcResult createRes = mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "stmt-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isCreated())
                .andReturn();

        FinanceBankStatementImportResponse created = objectMapper.readValue(
                createRes.getResponse().getContentAsString(), FinanceBankStatementImportResponse.class
        );
        assertThat(created.getStatus()).isEqualTo(StatementImportStatus.SEALED);
        assertThat(created.getLineCount()).isEqualTo(2);
        assertThat(created.getOpeningBalance()).isEqualByComparingTo("-1000.00");
        assertThat(created.getClosingBalance()).isEqualByComparingTo("2500.00");
        assertThat(created.getImportedBy()).isEqualTo("propadmin" + TEST_DOMAIN);
        assertThat(created.getSealedAt()).isNotNull();

        // Audit event persisted
        Integer auditCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE property_id = ? AND aggregate_type = 'BANK_STATEMENT_IMPORT' AND aggregate_id = ? AND event_type = 'BANK_STATEMENT_IMPORT_SEALED'",
                Integer.class, propAlpha.getId(), created.getId()
        );
        assertThat(auditCount).isEqualTo(1);

        // 2. Idempotency replay (same key + same payload, even with confirmDuplicateWarnings=true) returns 200 OK with existing batch
        validReq.setConfirmDuplicateWarnings(true);
        MvcResult replayRes = mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "stmt-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isOk())
                .andReturn();
        FinanceBankStatementImportResponse replayed = objectMapper.readValue(
                replayRes.getResponse().getContentAsString(), FinanceBankStatementImportResponse.class
        );
        assertThat(replayed.getId()).isEqualTo(created.getId());

        // 3. Same key + different payload -> 409 IdempotencyConflict
        FinanceBankStatementManualImportRequest conflictReq = buildRequest(
                from, to, "INR", new BigDecimal("0.00"), new BigDecimal("100.00"),
                null, null, false,
                List.of(line(1, from, StatementLineDirection.CREDIT, "100.00", "DIFF", "Different payload", null))
        );
        mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "stmt-key-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(conflictReq)))
                .andExpect(status().isConflict());

        // 4. Duplicate sourceFileSha256 under a new Idempotency-Key -> 409 Conflict
        validReq.setConfirmDuplicateWarnings(true);
        mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "stmt-key-dup-sha")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(validReq)))
                .andExpect(status().isConflict());

        // 5. Duplicate transaction warning (new batch sharing same row fingerprint without confirmDuplicateWarnings=true) -> 409 with warning metadata (no narration leak)
        FinanceBankStatementManualImportRequest dupRowReq = buildRequest(
                from, to, "INR", new BigDecimal("2500.00"), new BigDecimal("6500.00"),
                null, null, false,
                List.of(line(1, from.plusDays(1), StatementLineDirection.CREDIT, "4000.00", "NEFT-001", "Guest advance UPI/NEFT", null))
        );
        MvcResult warnRes = mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "stmt-key-warn-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dupRowReq)))
                .andExpect(status().isConflict())
                .andReturn();
        JsonNode warnJson = objectMapper.readTree(warnRes.getResponse().getContentAsString());
        assertThat(warnJson.get("duplicateWarnings").size()).isEqualTo(1);
        assertThat(warnRes.getResponse().getContentAsString()).doesNotContain("Guest advance UPI/NEFT");

        // Confirm duplicate warning -> legitimate repeated transaction allowed!
        dupRowReq.setConfirmDuplicateWarnings(true);
        MvcResult confirmedDupRes = mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "stmt-key-warn-confirmed")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(dupRowReq)))
                .andExpect(status().isCreated())
                .andReturn();
        FinanceBankStatementImportResponse confirmedBatch = objectMapper.readValue(
                confirmedDupRes.getResponse().getContentAsString(), FinanceBankStatementImportResponse.class
        );
        assertThat(confirmedBatch.getDuplicateWarnings()).hasSize(1);

        // 6. Invalid arithmetic, invalid running balance, out-of-range date, wrong currency -> atomic rollback (batch count stays 2)
        for (FinanceBankStatementManualImportRequest badReq : List.of(
                // Arithmetic mismatch
                buildRequest(from, to, "INR", new BigDecimal("0.00"), new BigDecimal("999.00"), null, null, false,
                        List.of(line(1, from, StatementLineDirection.CREDIT, "100.00", "R1", "Bad closing", null))),
                // Running balance mismatch
                buildRequest(from, to, "INR", new BigDecimal("0.00"), new BigDecimal("100.00"), null, null, false,
                        List.of(line(1, from, StatementLineDirection.CREDIT, "100.00", "R2", "Bad running", "50.00"))),
                // Transaction date outside [from, to]
                buildRequest(from, to, "INR", new BigDecimal("0.00"), new BigDecimal("100.00"), null, null, false,
                        List.of(line(1, to.plusDays(1), StatementLineDirection.CREDIT, "100.00", "R3", "Out of range", null))),
                // Currency mismatch
                buildRequest(from, to, "USD", new BigDecimal("0.00"), new BigDecimal("100.00"), null, null, false,
                        List.of(line(1, from, StatementLineDirection.CREDIT, "100.00", "R4", "Wrong currency", null)))
        )) {
            mockMvc.perform(post(baseUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .header("Idempotency-Key", "bad-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(badReq)))
                    .andExpect(status().isBadRequest());
        }
        Integer persistedBatches = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_bank_statement_imports WHERE property_id = ? AND bank_account_id = ?",
                Integer.class, propAlpha.getId(), bankAlphaId
        );
        assertThat(persistedBatches).isEqualTo(2);

        // 7. SEALED immutability via restricted pms_app SQL role & admin SQL
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "INSERT INTO finance_bank_statement_lines (property_id, bank_account_id, import_batch_id, line_sequence, transaction_date, value_date, direction, amount, narration, row_fingerprint) VALUES (?, ?, ?, 99, ?, ?, 'CREDIT', 1.00, 'Tamper', ?)",
                propAlpha.getId(), bankAlphaId, created.getId(), Date.valueOf(from), Date.valueOf(from), "b".repeat(64)
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "UPDATE finance_bank_statement_lines SET amount = 9999.00 WHERE import_batch_id = ?",
                created.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "DELETE FROM finance_bank_statement_lines WHERE import_batch_id = ?",
                created.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_statement_imports SET closing_balance = 99999.00 WHERE id = ?",
                created.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "DELETE FROM finance_bank_statement_imports WHERE id = ?",
                created.getId()
        )).isInstanceOf(DataAccessException.class);

        // pms_app cannot silently transition SEALED -> VOIDED directly in SQL
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_statement_imports SET status = 'VOIDED', voided_at = CURRENT_TIMESTAMP, voided_by = 'rogue', void_reason = 'tamper' WHERE id = ?",
                created.getId()
        )).isInstanceOf(DataAccessException.class);

        // 7b. Identical legitimate rows within a single batch are permitted cleanly
        FinanceBankStatementManualImportRequest sameBatchDupReq = buildRequest(
                from, to, "INR", new BigDecimal("0.00"), new BigDecimal("1000.00"),
                null, null, false,
                List.of(
                        line(1, from, StatementLineDirection.CREDIT, "500.00", "SAME-REF", "Same day identical UPI", null),
                        line(2, from, StatementLineDirection.CREDIT, "500.00", "SAME-REF", "Same day identical UPI", null)
                )
        );
        MvcResult sameBatchRes = mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "stmt-same-batch-dup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(sameBatchDupReq)))
                .andExpect(status().isCreated())
                .andReturn();
        assertThat(objectMapper.readValue(sameBatchRes.getResponse().getContentAsString(), FinanceBankStatementImportResponse.class).getLineCount())
                .isEqualTo(2);

        // 7c. Monetary precision: >2 decimals (100.001 / 1.999) and overflow rejected (400); max NUMERIC(18,2) accepted
        for (String badAmount : List.of("100.001", "1.999")) {
            FinanceBankStatementManualImportRequest badScaleReq = buildRequest(
                    from, to, "INR", new BigDecimal("0.00"), new BigDecimal(badAmount),
                    null, null, false,
                    List.of(line(1, from, StatementLineDirection.CREDIT, badAmount, "BAD-DEC", "Bad decimal", null))
            );
            mockMvc.perform(post(baseUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .header("Idempotency-Key", "bad-dec-" + badAmount)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(badScaleReq)))
                    .andExpect(status().isBadRequest());
        }
        FinanceBankStatementManualImportRequest maxNumericReq = buildRequest(
                from, to, "INR", new BigDecimal("0.00"), new BigDecimal("9999999999999999.99"),
                null, null, false,
                List.of(line(1, from, StatementLineDirection.CREDIT, "9999999999999999.99", "MAX-NUM", "Max NUMERIC(18,2)", null))
        );
        mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "stmt-max-num")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(maxNumericReq)))
                .andExpect(status().isCreated());

        // 8. Inactive bank account blocks new import, while historical statements remain readable
        FinanceBankAccountStatusUpdateRequest deact = new FinanceBankAccountStatusUpdateRequest();
        deact.setActive(false);
        mockMvc.perform(patch("/api/v1/properties/" + propAlpha.getId() + "/finance/reconciliation/bank-accounts/" + bankAlphaId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(deact)))
                .andExpect(status().isOk());

        FinanceBankStatementManualImportRequest inactiveReq = buildRequest(
                from, to, "INR", new BigDecimal("0.00"), new BigDecimal("50.00"),
                null, null, false,
                List.of(line(1, from, StatementLineDirection.CREDIT, "50.00", "INACT", "Should fail", null))
        );
        mockMvc.perform(post(baseUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "inactive-key")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(inactiveReq)))
                .andExpect(status().isBadRequest());

        // Readback works for ACCOUNTANT even after bank deactivation
        mockMvc.perform(get(baseUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());
        mockMvc.perform(get(baseUrl + "/" + created.getId()).header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());
        mockMvc.perform(get(baseUrl + "/" + created.getId() + "/lines").header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());

        // 9. Zero GL mutations and unchanged Cashbook/Bankbook
        Integer journalsAfter = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class, propAlpha.getId()
        );
        assertThat(journalsAfter).isEqualTo(journalsBefore);
        FinanceAccountBookResponse bankbookAfter = fetchBook(propAlpha.getId(), "bankbook");
        FinanceAccountBookResponse cashbookAfter = fetchBook(propAlpha.getId(), "cashbook");
        assertThat(bankbookAfter.getSummary().getClosingBalance()).isEqualByComparingTo(bankbookBefore.getSummary().getClosingBalance());
        assertThat(cashbookAfter.getSummary().getClosingBalance()).isEqualByComparingTo(cashbookBefore.getSummary().getClosingBalance());
    }

    @Test
    void concurrentDuplicateStatementImportsProduceSingleBatch() throws Exception {
        String betaUrl = "/api/v1/properties/" + propBeta.getId()
                + "/finance/reconciliation/bank-accounts/" + bankBetaId + "/statement-imports";
        String superToken = tokenFor(superAdminId, "superadmin" + TEST_DOMAIN);
        LocalDate from = propertyToday.minusDays(2);
        LocalDate to = propertyToday;
        String sharedKey = "concurrent-stmt-" + UUID.randomUUID();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<MvcResult>> futures = new ArrayList<>();

        for (int i = 0; i < 2; i++) {
            Callable<MvcResult> task = () -> {
                FinanceBankStatementManualImportRequest req = buildRequest(
                        from, to, "INR", new BigDecimal("0.00"), new BigDecimal("250.00"),
                        null, null, false,
                        List.of(line(1, to, StatementLineDirection.CREDIT, "250.00", "CONC-1", "Concurrent credit", "250.00"))
                );
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post(betaUrl)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                                .header("Idempotency-Key", sharedKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                        .andReturn();
            };
            futures.add(pool.submit(task));
        }

        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        go.countDown();

        List<Integer> statuses = new ArrayList<>();
        List<UUID> batchIds = new ArrayList<>();
        for (Future<MvcResult> f : futures) {
            MvcResult res = f.get(15, TimeUnit.SECONDS);
            statuses.add(res.getResponse().getStatus());
            FinanceBankStatementImportResponse body = objectMapper.readValue(
                    res.getResponse().getContentAsString(), FinanceBankStatementImportResponse.class
            );
            batchIds.add(body.getId());
        }
        pool.shutdownNow();

        assertThat(statuses).containsExactlyInAnyOrder(201, 200);
        assertThat(batchIds).hasSize(2);
        assertThat(batchIds.get(0)).isEqualTo(batchIds.get(1));
        Integer firstRaceCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_bank_statement_imports WHERE property_id = ? AND bank_account_id = ?",
                Integer.class, propBeta.getId(), bankBetaId
        );
        assertThat(firstRaceCount).isEqualTo(1);

        // Concurrent conflicting payloads under the same Idempotency-Key -> one 201 and one 409 Conflict
        String conflictKey = "concurrent-conflict-" + UUID.randomUUID();
        ExecutorService conflictPool = Executors.newFixedThreadPool(2);
        CountDownLatch ready2 = new CountDownLatch(2);
        CountDownLatch go2 = new CountDownLatch(1);
        List<Future<Integer>> conflictFutures = new ArrayList<>();
        for (String amt : List.of("300.00", "400.00")) {
            conflictFutures.add(conflictPool.submit(() -> {
                FinanceBankStatementManualImportRequest req = buildRequest(
                        from, to, "INR", new BigDecimal("0.00"), new BigDecimal(amt),
                        null, null, false,
                        List.of(line(1, to, StatementLineDirection.CREDIT, amt, "CC-" + amt, "Concurrent conflict " + amt, null))
                );
                ready2.countDown();
                go2.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post(betaUrl)
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                                .header("Idempotency-Key", conflictKey)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(req)))
                        .andReturn().getResponse().getStatus();
            }));
        }
        assertThat(ready2.await(5, TimeUnit.SECONDS)).isTrue();
        go2.countDown();
        List<Integer> conflictStatuses = new ArrayList<>();
        for (Future<Integer> f : conflictFutures) {
            conflictStatuses.add(f.get(15, TimeUnit.SECONDS));
        }
        conflictPool.shutdownNow();
        assertThat(conflictStatuses).containsExactlyInAnyOrder(201, 409);
        Integer count = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_bank_statement_imports WHERE property_id = ? AND bank_account_id = ?",
                Integer.class, propBeta.getId(), bankBetaId
        );
        assertThat(count).isEqualTo(2);
    }

    @Test
    void rbacAndCrossPropertyAndCrossAccountIsolationEnforced() throws Exception {
        String alphaUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId + "/statement-imports";
        String crossAccountUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankBetaId + "/statement-imports";
        String crossPropUrl = "/api/v1/properties/" + propBeta.getId()
                + "/finance/reconciliation/bank-accounts/" + bankBetaId + "/statement-imports";

        String payload = objectMapper.writeValueAsString(buildRequest(
                propertyToday, propertyToday, "INR", BigDecimal.ZERO, new BigDecimal("10.00"),
                null, null, false,
                List.of(line(1, propertyToday, StatementLineDirection.CREDIT, "10.00", "R", "N", null))
        ));

        // Unauthenticated -> 401
        mockMvc.perform(get(alphaUrl)).andExpect(status().isUnauthorized());

        // RECEPTIONIST & VIEWER -> 403
        for (String tok : List.of(
                tokenFor(receptionistAlphaId, "recep" + TEST_DOMAIN),
                tokenFor(viewerAlphaId, "viewer" + TEST_DOMAIN)
        )) {
            mockMvc.perform(get(alphaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + tok))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(alphaUrl)
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                            .header("Idempotency-Key", "k-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isForbidden());
        }

        // ACCOUNTANT -> 200 GET, 403 POST
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        mockMvc.perform(get(alphaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());
        mockMvc.perform(post(alphaUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken)
                        .header("Idempotency-Key", "k-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isForbidden());

        // Cross-property -> 404; Cross-account (bankBeta under propAlpha) -> 404
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        mockMvc.perform(get(crossPropUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(get(crossAccountUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(crossAccountUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "k-" + UUID.randomUUID())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(payload))
                .andExpect(status().isNotFound());

        // Direct SQL cross-account FK rejection
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_statement_imports (property_id, bank_account_id, import_source, statement_from, statement_to, currency, opening_balance, closing_balance, idempotency_key, request_fingerprint, line_count, status, imported_by) VALUES (?, ?, 'MANUAL_ENTRY', ?, ?, 'INR', 0.00, 10.00, 'sql-cross', ?, 1, 'DRAFT', 'sql')",
                propAlpha.getId(), bankBetaId, Date.valueOf(propertyToday), Date.valueOf(propertyToday), "c".repeat(64)
        )).isInstanceOf(DataAccessException.class);
    }

    private FinanceBankStatementManualImportRequest buildRequest(
            LocalDate from,
            LocalDate to,
            String currency,
            BigDecimal opening,
            BigDecimal closing,
            String fileName,
            String fileSha,
            boolean confirmDup,
            List<FinanceBankStatementLineRequest> lines
    ) {
        FinanceBankStatementManualImportRequest r = new FinanceBankStatementManualImportRequest();
        r.setStatementFrom(from);
        r.setStatementTo(to);
        r.setCurrency(currency);
        r.setOpeningBalance(opening);
        r.setClosingBalance(closing);
        r.setSourceFileName(fileName);
        r.setSourceFileSha256(fileSha);
        r.setConfirmDuplicateWarnings(confirmDup);
        r.setLines(lines);
        return r;
    }

    private FinanceBankStatementLineRequest line(
            int seq,
            LocalDate date,
            StatementLineDirection dir,
            String amount,
            String ref,
            String narration,
            String runningBalance
    ) {
        FinanceBankStatementLineRequest l = new FinanceBankStatementLineRequest();
        l.setLineSequence(seq);
        l.setTransactionDate(date);
        l.setValueDate(date);
        l.setDirection(dir);
        l.setAmount(new BigDecimal(amount));
        l.setBankReference(ref);
        l.setNarration(narration);
        l.setRunningStatementBalance(runningBalance != null ? new BigDecimal(runningBalance) : null);
        return l;
    }

    private UUID registerBank(UUID propertyId, String label, UUID staffId, String email) throws Exception {
        UUID gl1020 = findAccountId(propertyId, "1020");
        FinanceBankAccountCreateRequest req = new FinanceBankAccountCreateRequest();
        req.setGlAccountId(gl1020);
        req.setAccountLabel(label);
        req.setBankName("HDFC Bank");
        req.setMaskedAccountNumber("XXXX1234");
        req.setAccountType(BankAccountType.CURRENT);
        req.setCurrency("INR");
        MvcResult res = mockMvc.perform(post("/api/v1/properties/" + propertyId + "/finance/reconciliation/bank-accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tokenFor(staffId, email))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), FinanceBankAccountResponse.class).getId();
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
                entryId, propertyId, periodId, "JE-22C2-" + entryId.toString().substring(0, 8), Date.valueOf(date), Date.valueOf(date)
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
        p.setAddressLine1("123 Statement Rd");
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
                "ALTER TABLE finance_bank_statement_lines DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_bank_statement_imports DISABLE TRIGGER USER; " +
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
                    "DELETE FROM finance_bank_statement_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM finance_bank_statement_imports WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM finance_bank_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('ST_ALPHA', 'ST_BETA');"
            );
        } finally {
            adminJdbcTemplate.execute(
                    "ALTER TABLE staff_security_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_statement_lines ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_statement_imports ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_journal_lines ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_journal_entries ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_accounting_periods ENABLE TRIGGER USER; " +
                    "ALTER TABLE property_financial_settings ENABLE TRIGGER USER;"
            );
        }
    }
}
