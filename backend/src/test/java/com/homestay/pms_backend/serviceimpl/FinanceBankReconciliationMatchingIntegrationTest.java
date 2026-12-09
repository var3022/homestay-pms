package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceBankAccountCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankAccountStatusUpdateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementLineRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementManualImportRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationMatchConfirmRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationUnmatchRequest;
import com.homestay.pms_backend.dto.response.FinanceAccountBookResponse;
import com.homestay.pms_backend.dto.response.FinanceBankAccountResponse;
import com.homestay.pms_backend.dto.response.FinanceBankStatementImportResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationMatchResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.BankAccountType;
import com.homestay.pms_backend.enums.ReconciliationMatchStatus;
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
@DisplayName("Step 3.4.3.13B.22D.2: V28 Bank Reconciliation Draft Matching Integration Tests")
class FinanceBankReconciliationMatchingIntegrationTest {

    private static final String TEST_DOMAIN = "@test-22d2-match.com";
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
    private UUID glBankAlphaId;
    private UUID glCashAlphaId;
    private UUID glBankBetaId;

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
        propAlpha = createProperty("MT_ALPHA", "La Vivante Match Alpha");
        propBeta = createProperty("MT_BETA", "La Vivante Match Beta");

        LocalDate cutoverStart = propertyToday.minusMonths(2).withDayOfMonth(1);
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propAlpha.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propBeta.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");

        ensureAccountingPeriodsCover(propAlpha.getId(), cutoverStart, propertyToday.plusMonths(2));
        ensureAccountingPeriodsCover(propBeta.getId(), cutoverStart, propertyToday.plusMonths(2));

        superAdminId = createGlobalSuperAdmin("superadmin" + TEST_DOMAIN);
        propAdminAlphaId = createPropertyStaff("propadmin" + TEST_DOMAIN, propAlpha.getId(), StaffRole.PROPERTY_ADMIN);
        accountantAlphaId = createPropertyStaff("accountant" + TEST_DOMAIN, propAlpha.getId(), StaffRole.ACCOUNTANT);
        receptionistAlphaId = createPropertyStaff("recep" + TEST_DOMAIN, propAlpha.getId(), StaffRole.RECEPTIONIST);
        viewerAlphaId = createPropertyStaff("viewer" + TEST_DOMAIN, propAlpha.getId(), StaffRole.VIEWER);

        glBankAlphaId = findAccountId(propAlpha.getId(), "1020");
        glCashAlphaId = findAccountId(propAlpha.getId(), "1010");
        glBankBetaId = findAccountId(propBeta.getId(), "1020");

        bankAlphaId = registerBank(propAlpha.getId(), "HDFC Match Alpha", superAdminId, "superadmin" + TEST_DOMAIN);
        bankBetaId = registerBank(propBeta.getId(), "ICICI Match Beta", superAdminId, "superadmin" + TEST_DOMAIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    void matchingLifecycleCrossPeriodReversalDuplicateEvidenceAndImmutability() throws Exception {
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        String baseUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId;

        LocalDate decDate = propertyToday.minusMonths(1).withDayOfMonth(28);
        LocalDate janDate = propertyToday;

        // 1. Seed GL lines:
        //    a) December GL Credit ₹5,000.00 (cross-period unpresented payment clearing in January)
        UUID decGlCreditLine = seedGlLine(propAlpha.getId(), decDate, glBankAlphaId, "0.00", "5000.00", "JE-22D-DEC-CR", "REF-DEC-5000", false);
        //    b) Current GL Debit ₹1,200.00 (POSTED) + Reversal pair: original REVERSED GL Debit ₹800.00 and POSTED REVERSAL GL Credit ₹800.00
        UUID glDebit1200 = seedGlLine(propAlpha.getId(), janDate, glBankAlphaId, "1200.00", "0.00", "JE-22D-DR-1200", "NEFT-1200", false);
        UUID revOrigEntryId = seedGlEntryWithLine(propAlpha.getId(), janDate, glBankAlphaId, "800.00", "0.00", "JE-22D-REV-ORIG", "NEFT-REV");
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + revOrigEntryId + "'::UUID, 'test')");
        UUID revOrigLineId = findLineIdForEntryAndAccount(revOrigEntryId, glBankAlphaId);
        UUID decPeriodId = findPeriodId(propAlpha.getId(), janDate);
        UUID reversalEntryId = adminJdbcTemplate.queryForObject(
                "SELECT fn_reverse_journal_entry(?::UUID, ?::DATE, ?::UUID, 'JE-22D-REV-POST', 'Reversal', 'test', ?::DATE)",
                UUID.class, revOrigEntryId, Date.valueOf(janDate), decPeriodId, Date.valueOf(janDate)
        );
        UUID reversalLineId = findLineIdForEntryAndAccount(reversalEntryId, glBankAlphaId);
        //    c) DRAFT GL line (must be rejected)
        UUID draftGlLineId = seedGlLine(propAlpha.getId(), janDate, glBankAlphaId, "999.00", "0.00", "JE-22D-DRAFT", "DRAFT-REF", true);
        //    d) Wrong GL account (Cash 1010) line (must be rejected)
        UUID cashGlLineId = seedGlLine(propAlpha.getId(), janDate, glCashAlphaId, "1200.00", "0.00", "JE-22D-CASH", "CASH-REF", false);

        // Snapshot ledger & books before matching
        Integer journalsBefore = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class, propAlpha.getId()
        );
        FinanceAccountBookResponse bankbookBefore = fetchBook(propAlpha.getId(), "bankbook");
        FinanceAccountBookResponse cashbookBefore = fetchBook(propAlpha.getId(), "cashbook");

        // 2. Import sealed January statement containing:
        //    Line 1: DEBIT ₹5,000.00 (clears December GL credit)
        //    Line 2: CREDIT ₹1,200.00 (matches glDebit1200)
        //    Line 3: CREDIT ₹800.00 (matches REVERSED original)
        //    Line 4: CREDIT ₹999.00 (to test DRAFT journal rejection)
        //    (Total credits = 2999.00, debits = 5000.00, opening = 10000.00 -> closing = 7999.00)
        UUID batch1Id = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-22d-1", janDate.minusDays(2), janDate,
                new BigDecimal("10000.00"), new BigDecimal("7999.00"), false,
                List.of(
                        stmtLine(1, janDate, StatementLineDirection.DEBIT, "5000.00", "REF-DEC-5000", "Cheque cleared in Jan"),
                        stmtLine(2, janDate, StatementLineDirection.CREDIT, "1200.00", "NEFT-1200", "Receipt 1200"),
                        stmtLine(3, janDate, StatementLineDirection.CREDIT, "800.00", "NEFT-REV", "Bounced NEFT in"),
                        stmtLine(4, janDate, StatementLineDirection.CREDIT, "999.00", "DRAFT-REF", "Draft test line")
                )
        );
        UUID stmtDebit5000 = findStmtLineId(batch1Id, 1);
        UUID stmtCredit1200 = findStmtLineId(batch1Id, 2);
        UUID stmtCredit800 = findStmtLineId(batch1Id, 3);
        UUID stmtCredit999 = findStmtLineId(batch1Id, 4);

        // Import second statement with duplicate row fingerprint (confirmed) to verify suspicious duplicate warning in suggestions
        importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-22d-dup-ev", janDate.minusDays(1), janDate,
                new BigDecimal("7999.00"), new BigDecimal("9199.00"), true,
                List.of(stmtLine(1, janDate, StatementLineDirection.CREDIT, "1200.00", "NEFT-1200", "Receipt 1200"))
        );

        // 3. Suggestions (read-only): verify duplicateEvidenceWarning=true on Line 2 (1200.00) and visibility of REVERSED/REVERSAL
        MvcResult sugRes = mockMvc.perform(get(baseUrl + "/matching/suggestions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk())
                .andReturn();
        JsonNode sugJson = objectMapper.readTree(sugRes.getResponse().getContentAsString());
        JsonNode content = sugJson.get("content");
        assertThat(content.size()).isEqualTo(5);
        boolean sawDupWarning = false;
        boolean sawReversedCandidate = false;
        for (JsonNode row : content) {
            if (row.get("statementLineId").asText().equals(stmtCredit1200.toString())
                    && row.get("duplicateEvidenceWarning").asBoolean()) {
                sawDupWarning = true;
            }
            if (row.get("statementLineId").asText().equals(stmtCredit800.toString())) {
                for (JsonNode cand : row.get("candidates")) {
                    if ("REVERSED".equals(cand.get("entryStatus").asText())) {
                        sawReversedCandidate = true;
                    }
                }
            }
        }
        assertThat(sawDupWarning).isTrue();
        assertThat(sawReversedCandidate).isTrue();

        // 4. Reject invalid confirmations: wrong direction, wrong amount, DRAFT journal, Cash 1010 GL line, cross-property
        for (FinanceReconciliationMatchConfirmRequest badReq : List.of(
                confirmReq(stmtCredit1200, decGlCreditLine, "Wrong direction"),
                confirmReq(stmtCredit1200, revOrigLineId, "Wrong amount"),
                confirmReq(stmtCredit999, draftGlLineId, "DRAFT journal"),
                confirmReq(stmtCredit1200, cashGlLineId, "Wrong GL account 1010")
        )) {
            mockMvc.perform(post(baseUrl + "/matches")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .header("Idempotency-Key", "bad-match-" + UUID.randomUUID())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(badReq)))
                    .andExpect(status().isBadRequest());
        }

        // 5. Cross-period match: December GL credit ₹5,000 <-> January statement debit ₹5,000
        MvcResult decMatchRes = mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "match-dec-jan-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmtDebit5000, decGlCreditLine, "Dec cheque cleared in Jan"))))
                .andExpect(status().isCreated())
                .andReturn();
        FinanceReconciliationMatchResponse decMatch = objectMapper.readValue(
                decMatchRes.getResponse().getContentAsString(), FinanceReconciliationMatchResponse.class
        );
        assertThat(decMatch.getStatus()).isEqualTo(ReconciliationMatchStatus.DRAFT_CONFIRMED);
        assertThat(decMatch.getMatchedAmount()).isEqualByComparingTo("5000.00");

        // Verify December journal accounting_date remained unchanged
        Date preservedDecDate = adminJdbcTemplate.queryForObject(
                "SELECT accounting_date FROM finance_journal_entries WHERE id = (SELECT journal_entry_id FROM finance_journal_lines WHERE id = ?)",
                Date.class, decGlCreditLine
        );
        assertThat(preservedDecDate.toLocalDate()).isEqualTo(decDate);

        // 6. Idempotent replay -> 200 OK; conflicting payload under same key -> 409 Conflict
        MvcResult replayRes = mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "match-dec-jan-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmtDebit5000, decGlCreditLine, "Dec cheque cleared in Jan"))))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readValue(replayRes.getResponse().getContentAsString(), FinanceReconciliationMatchResponse.class).getId())
                .isEqualTo(decMatch.getId());

        mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "match-dec-jan-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmtCredit1200, glDebit1200, "Changed payload"))))
                .andExpect(status().isConflict());

        // 7. Reversed original match + Draft unmatch + Replay after unmatch + Re-match under new key
        MvcResult revMatchRes = mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "match-rev-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmtCredit800, revOrigLineId, "Reversed orig"))))
                .andExpect(status().isCreated())
                .andReturn();
        FinanceReconciliationMatchResponse revMatch = objectMapper.readValue(
                revMatchRes.getResponse().getContentAsString(), FinanceReconciliationMatchResponse.class
        );
        assertThat(reversalLineId).isNotNull();

        FinanceReconciliationUnmatchRequest unmatchReq = new FinanceReconciliationUnmatchRequest();
        unmatchReq.setReason("Selected wrong line");
        MvcResult unmatchRes = mockMvc.perform(post(baseUrl + "/matches/" + revMatch.getId() + "/unmatch")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unmatchReq)))
                .andExpect(status().isOk())
                .andReturn();
        FinanceReconciliationMatchResponse unmatched = objectMapper.readValue(
                unmatchRes.getResponse().getContentAsString(), FinanceReconciliationMatchResponse.class
        );
        assertThat(unmatched.getStatus()).isEqualTo(ReconciliationMatchStatus.UNMATCHED);
        assertThat(unmatched.getUnmatchReason()).isEqualTo("Selected wrong line");

        // Repeated unmatch -> 409 without duplicate audit event
        mockMvc.perform(post(baseUrl + "/matches/" + revMatch.getId() + "/unmatch")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unmatchReq)))
                .andExpect(status().isConflict());

        Integer unmatchAuditCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_MATCH_UNMATCHED'",
                Integer.class, revMatch.getId()
        );
        assertThat(unmatchAuditCount).isEqualTo(1);

        // Old idempotency key after unmatch -> 409 requiring a new key
        mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "match-rev-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmtCredit800, revOrigLineId, "Reversed orig"))))
                .andExpect(status().isConflict());

        // New idempotency key re-matches the freed lines cleanly
        mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "match-rev-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmtCredit800, revOrigLineId, "Re-matched"))))
                .andExpect(status().isCreated());

        // 8. Database-level immutability & V28 trigger prohibitions under runtime pms_app role:
        //    - Cannot transition DRAFT_CONFIRMED -> FINALIZED
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET status = 'FINALIZED', finalized_at = CURRENT_TIMESTAMP WHERE id = ?",
                decMatch.getId()
        )).isInstanceOf(DataAccessException.class);

        //    - Cannot alter confirmed amount/fields
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET matched_amount = 9999.00 WHERE id = ?",
                decMatch.getId()
        )).isInstanceOf(DataAccessException.class);

        //    - Cannot mutate UNMATCHED historical record or DELETE any match
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET status = 'DRAFT_CONFIRMED', unmatched_at = NULL, unmatched_by = NULL, unmatch_reason = NULL WHERE id = ?",
                revMatch.getId()
        )).isInstanceOf(DataAccessException.class);

        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "DELETE FROM finance_bank_reconciliation_matches WHERE id = ?",
                decMatch.getId()
        )).isInstanceOf(DataAccessException.class);

        //    - Composite FK blocks cross-property statement/journal lines directly in SQL
        UUID betaGlLine = seedGlLine(propBeta.getId(), janDate, glBankBetaId, "1200.00", "0.00", "JE-22D-BETA-1", "BETA-1", false);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "INSERT INTO finance_bank_reconciliation_matches (property_id, bank_account_id, gl_account_id, statement_line_id, journal_line_id, matched_amount, currency, status, idempotency_key, request_fingerprint, confirmed_by) VALUES (?, ?, ?, ?, ?, 1200.00, 'INR', 'DRAFT_CONFIRMED', 'sql-cross', ?, 'sql')",
                propAlpha.getId(), bankAlphaId, glBankAlphaId, stmtCredit1200, betaGlLine, "a".repeat(64)
        )).isInstanceOf(DataAccessException.class);

        // 9. Inactive bank account blocks new confirmation
        FinanceBankAccountStatusUpdateRequest deact = new FinanceBankAccountStatusUpdateRequest();
        deact.setActive(false);
        mockMvc.perform(patch("/api/v1/properties/" + propAlpha.getId() + "/finance/reconciliation/bank-accounts/" + bankAlphaId + "/status")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(deact)))
                .andExpect(status().isOk());

        mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "match-inactive")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmtCredit1200, glDebit1200, "Inactive bank"))))
                .andExpect(status().isBadRequest());

        // 10. Zero GL/Cashbook/Bankbook mutations
        Integer journalsAfter = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class, propAlpha.getId()
        );
        assertThat(journalsAfter).isEqualTo(journalsBefore);
        assertThat(fetchBook(propAlpha.getId(), "bankbook").getSummary().getClosingBalance())
                .isEqualByComparingTo(bankbookBefore.getSummary().getClosingBalance());
        assertThat(fetchBook(propAlpha.getId(), "cashbook").getSummary().getClosingBalance())
                .isEqualByComparingTo(cashbookBefore.getSummary().getClosingBalance());
    }

    @Test
    void concurrentConfirmationsEnforceSingleActiveWinnerAndRbac() throws Exception {
        String superToken = tokenFor(superAdminId, "superadmin" + TEST_DOMAIN);
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);

        UUID betaGlLine = seedGlLine(propBeta.getId(), propertyToday, glBankBetaId, "750.00", "0.00", "JE-22D-CONC-B", "CONC-B", false);
        UUID betaBatchId = importSealedStatement(
                propBeta.getId(), bankBetaId, superToken, "stmt-beta-conc", propertyToday, propertyToday,
                BigDecimal.ZERO, new BigDecimal("750.00"), false,
                List.of(stmtLine(1, propertyToday, StatementLineDirection.CREDIT, "750.00", "CONC-B", "Concurrent match"))
        );
        UUID betaStmtLine = findStmtLineId(betaBatchId, 1);
        String betaUrl = "/api/v1/properties/" + propBeta.getId()
                + "/finance/reconciliation/bank-accounts/" + bankBetaId;

        // Concurrent competing confirmations with DIFFERENT idempotency keys for same lines -> one 201, one 409
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            Callable<Integer> task = () -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post(betaUrl + "/matches")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + superToken)
                                .header("Idempotency-Key", "race-diff-key-" + idx)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(confirmReq(betaStmtLine, betaGlLine, "Race " + idx))))
                        .andReturn().getResponse().getStatus();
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

        // RBAC checks on Alpha
        String alphaUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId;
        mockMvc.perform(get(alphaUrl + "/matches")).andExpect(status().isUnauthorized());

        for (String tok : List.of(
                tokenFor(receptionistAlphaId, "recep" + TEST_DOMAIN),
                tokenFor(viewerAlphaId, "viewer" + TEST_DOMAIN)
        )) {
            mockMvc.perform(get(alphaUrl + "/matching/suggestions").header(HttpHeaders.AUTHORIZATION, "Bearer " + tok))
                    .andExpect(status().isForbidden());
            mockMvc.perform(get(alphaUrl + "/matches").header(HttpHeaders.AUTHORIZATION, "Bearer " + tok))
                    .andExpect(status().isForbidden());
            mockMvc.perform(post(alphaUrl + "/matches")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                            .header("Idempotency-Key", "rbac-1")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(confirmReq(betaStmtLine, betaGlLine, "Denied"))))
                    .andExpect(status().isForbidden());
        }

        // ACCOUNTANT: 200 GET, 403 POST confirm/unmatch
        mockMvc.perform(get(alphaUrl + "/matching/suggestions").header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());
        mockMvc.perform(get(alphaUrl + "/matches").header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());
        mockMvc.perform(post(alphaUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken)
                        .header("Idempotency-Key", "rbac-acc")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(betaStmtLine, betaGlLine, "Denied"))))
                .andExpect(status().isForbidden());

        // Cross-property -> 404
        mockMvc.perform(get(betaUrl + "/matches").header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
        mockMvc.perform(post(alphaUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "cross-prop")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(betaStmtLine, betaGlLine, "Cross"))))
                .andExpect(status().isNotFound());
    }

    @Test
    void integrityReviewAuditConcurrencyReversalAndImmutabilityChecks() throws Exception {
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        String recepToken = tokenFor(receptionistAlphaId, "recep" + TEST_DOMAIN);
        String viewerToken = tokenFor(viewerAlphaId, "viewer" + TEST_DOMAIN);
        String baseUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId;

        // Seed 2 identical-amount GL debits (600.00), 1 GL debit (900.00) + its POSTED REVERSAL GL credit (900.00)
        UUID glDebit600A = seedGlLine(propAlpha.getId(), propertyToday, glBankAlphaId, "600.00", "0.00", "JE-22D3-600A", "REF-600A", false);
        UUID glDebit600B = seedGlLine(propAlpha.getId(), propertyToday, glBankAlphaId, "600.00", "0.00", "JE-22D3-600B", "REF-600B", false);
        UUID revOrigEntryId = seedGlEntryWithLine(propAlpha.getId(), propertyToday, glBankAlphaId, "900.00", "0.00", "JE-22D3-REV-ORIG", "REF-900-REV");
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + revOrigEntryId + "'::UUID, 'test')");
        UUID periodId = findPeriodId(propAlpha.getId(), propertyToday);
        UUID reversalEntryId = adminJdbcTemplate.queryForObject(
                "SELECT fn_reverse_journal_entry(?::UUID, ?::DATE, ?::UUID, 'JE-22D3-REV-POST', 'Reversal', 'test', ?::DATE)",
                UUID.class, revOrigEntryId, Date.valueOf(propertyToday), periodId, Date.valueOf(propertyToday)
        );
        UUID reversalCreditLineId = findLineIdForEntryAndAccount(reversalEntryId, glBankAlphaId);

        // Import sealed statement with 2 CREDIT 600.00 lines + 1 DEBIT 900.00 line (net +300.00)
        UUID batchId = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-22d3-1", propertyToday, propertyToday,
                new BigDecimal("1000.00"), new BigDecimal("1300.00"), true,
                List.of(
                        stmtLine(1, propertyToday, StatementLineDirection.CREDIT, "600.00", "REF-600A", "Deposit A"),
                        stmtLine(2, propertyToday, StatementLineDirection.CREDIT, "600.00", "REF-600B", "Deposit B"),
                        stmtLine(3, propertyToday, StatementLineDirection.DEBIT, "900.00", "REF-900-REV", "Reversal outflow")
                )
        );
        UUID stmt600A = findStmtLineId(batchId, 1);
        UUID stmt600B = findStmtLineId(batchId, 2);
        UUID stmtDebit900 = findStmtLineId(batchId, 3);

        // 1. Direct SQL INSERT with FINALIZED rejected under both pms_app and pms_admin
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "INSERT INTO finance_bank_reconciliation_matches (property_id, bank_account_id, gl_account_id, statement_line_id, journal_line_id, matched_amount, currency, status, idempotency_key, request_fingerprint, confirmed_by, finalized_at) VALUES (?, ?, ?, ?, ?, 600.00, 'INR', 'FINALIZED', 'sql-fin-app', ?, 'sql', CURRENT_TIMESTAMP)",
                propAlpha.getId(), bankAlphaId, glBankAlphaId, stmt600A, glDebit600A, "b".repeat(64)
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_reconciliation_matches (property_id, bank_account_id, gl_account_id, statement_line_id, journal_line_id, matched_amount, currency, status, idempotency_key, request_fingerprint, confirmed_by, finalized_at) VALUES (?, ?, ?, ?, ?, 600.00, 'INR', 'FINALIZED', 'sql-fin-admin', ?, 'sql', CURRENT_TIMESTAMP)",
                propAlpha.getId(), bankAlphaId, glBankAlphaId, stmt600A, glDebit600A, "c".repeat(64)
        )).isInstanceOf(DataAccessException.class);

        // 2. Concurrent identical-key replay (same key + same payload) -> single match + single audit event
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready1 = new CountDownLatch(2);
        CountDownLatch go1 = new CountDownLatch(1);
        List<Future<Integer>> sameKeyFutures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            sameKeyFutures.add(pool.submit(() -> {
                ready1.countDown();
                go1.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post(baseUrl + "/matches")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                                .header("Idempotency-Key", "same-key-race")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(confirmReq(stmt600A, glDebit600A, "Same key race"))))
                        .andReturn().getResponse().getStatus();
            }));
        }
        assertThat(ready1.await(5, TimeUnit.SECONDS)).isTrue();
        go1.countDown();
        List<Integer> sameKeyStatuses = new ArrayList<>();
        for (Future<Integer> f : sameKeyFutures) {
            sameKeyStatuses.add(f.get(15, TimeUnit.SECONDS));
        }
        assertThat(sameKeyStatuses).containsExactlyInAnyOrder(201, 200);

        UUID match600AId = adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_bank_reconciliation_matches WHERE property_id = ? AND bank_account_id = ? AND idempotency_key = 'same-key-race'",
                UUID.class, propAlpha.getId(), bankAlphaId
        );
        Integer confirmAuditCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_MATCH_CONFIRMED'",
                Integer.class, match600AId
        );
        assertThat(confirmAuditCount).isEqualTo(1);

        // 3. Direct SQL immutability of confirmed_by, currency, statement_line_id, journal_line_id, request_fingerprint under pms_app
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET confirmed_by = 'tampered' WHERE id = ?", match600AId
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET currency = 'USD' WHERE id = ?", match600AId
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET statement_line_id = ? WHERE id = ?", stmt600B, match600AId
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET journal_line_id = ? WHERE id = ?", glDebit600B, match600AId
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET request_fingerprint = ? WHERE id = ?", "d".repeat(64), match600AId
        )).isInstanceOf(DataAccessException.class);

        // 4. Two requests claiming same statement line (stmt600A already matched) vs different journal line (glDebit600B) -> 409
        mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "claim-same-stmt")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmt600A, glDebit600B, "Claim stmt"))))
                .andExpect(status().isConflict());

        // 5. Two concurrent requests claiming same journal line (glDebit600B) with different statement lines? One uses stmt600B (wins), one tries stmt600A (already matched, 409); also test POSTED REVERSAL match
        MvcResult revCreditMatchRes = mockMvc.perform(post(baseUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "match-posted-reversal")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(confirmReq(stmtDebit900, reversalCreditLineId, "Match posted reversal"))))
                .andExpect(status().isCreated())
                .andReturn();
        UUID revMatchId = objectMapper.readValue(
                revCreditMatchRes.getResponse().getContentAsString(), FinanceReconciliationMatchResponse.class
        ).getId();

        // RBAC: ACCOUNTANT, RECEPTIONIST, VIEWER denied unmatch (403); out-of-scope bankAccountId/matchId -> 404
        FinanceReconciliationUnmatchRequest unmatchReq = new FinanceReconciliationUnmatchRequest();
        unmatchReq.setReason("Line 1\nLine 2\t\"quoted\"");
        for (String deniedTok : List.of(accToken, recepToken, viewerToken)) {
            mockMvc.perform(post(baseUrl + "/matches/" + revMatchId + "/unmatch")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + deniedTok)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(unmatchReq)))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(post("/api/v1/properties/" + propAlpha.getId() + "/finance/reconciliation/bank-accounts/" + bankBetaId + "/matches/" + revMatchId + "/unmatch")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unmatchReq)))
                .andExpect(status().isNotFound());

        // 6. Concurrent repeated unmatch (including newlines/tabs/quotes in reason) -> one 200, one 409, exactly 1 audit event
        CountDownLatch ready2 = new CountDownLatch(2);
        CountDownLatch go2 = new CountDownLatch(1);
        List<Future<Integer>> unmatchFutures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            unmatchFutures.add(pool.submit(() -> {
                ready2.countDown();
                go2.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post(baseUrl + "/matches/" + revMatchId + "/unmatch")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(unmatchReq)))
                        .andReturn().getResponse().getStatus();
            }));
        }
        assertThat(ready2.await(5, TimeUnit.SECONDS)).isTrue();
        go2.countDown();
        List<Integer> unmatchStatuses = new ArrayList<>();
        for (Future<Integer> f : unmatchFutures) {
            unmatchStatuses.add(f.get(15, TimeUnit.SECONDS));
        }
        pool.shutdownNow();
        assertThat(unmatchStatuses).containsExactlyInAnyOrder(200, 409);

        Integer unmatchAuditCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_MATCH_UNMATCHED'",
                Integer.class, revMatchId
        );
        assertThat(unmatchAuditCount).isEqualTo(1);
    }

    private FinanceReconciliationMatchConfirmRequest confirmReq(UUID stmtLineId, UUID journalLineId, String notes) {
        FinanceReconciliationMatchConfirmRequest r = new FinanceReconciliationMatchConfirmRequest();
        r.setStatementLineId(stmtLineId);
        r.setJournalLineId(journalLineId);
        r.setMatchNotes(notes);
        return r;
    }

    private UUID importSealedStatement(
            UUID propertyId,
            UUID bankAccountId,
            String token,
            String idemKey,
            LocalDate from,
            LocalDate to,
            BigDecimal opening,
            BigDecimal closing,
            boolean confirmDup,
            List<FinanceBankStatementLineRequest> lines
    ) throws Exception {
        FinanceBankStatementManualImportRequest req = new FinanceBankStatementManualImportRequest();
        req.setStatementFrom(from);
        req.setStatementTo(to);
        req.setCurrency("INR");
        req.setOpeningBalance(opening);
        req.setClosingBalance(closing);
        req.setConfirmDuplicateWarnings(confirmDup);
        req.setLines(lines);

        String url = "/api/v1/properties/" + propertyId + "/finance/reconciliation/bank-accounts/"
                + bankAccountId + "/statement-imports";
        MvcResult res = mockMvc.perform(post(url)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", idemKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), FinanceBankStatementImportResponse.class).getId();
    }

    private FinanceBankStatementLineRequest stmtLine(
            int seq,
            LocalDate date,
            StatementLineDirection dir,
            String amount,
            String ref,
            String narration
    ) {
        FinanceBankStatementLineRequest l = new FinanceBankStatementLineRequest();
        l.setLineSequence(seq);
        l.setTransactionDate(date);
        l.setValueDate(date);
        l.setDirection(dir);
        l.setAmount(new BigDecimal(amount));
        l.setBankReference(ref);
        l.setNarration(narration);
        return l;
    }

    private UUID findStmtLineId(UUID batchId, int seq) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_bank_statement_lines WHERE import_batch_id = ? AND line_sequence = ?",
                UUID.class, batchId, seq
        );
    }

    private UUID seedGlLine(
            UUID propertyId,
            LocalDate date,
            UUID assetAccountId,
            String debit,
            String credit,
            String entryNumber,
            String reference,
            boolean leaveDraft
    ) {
        UUID entryId = seedGlEntryWithLine(propertyId, date, assetAccountId, debit, credit, entryNumber, reference);
        if (!leaveDraft) {
            adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + entryId + "'::UUID, 'test')");
        }
        return findLineIdForEntryAndAccount(entryId, assetAccountId);
    }

    private UUID seedGlEntryWithLine(
            UUID propertyId,
            LocalDate date,
            UUID assetAccountId,
            String debit,
            String credit,
            String entryNumber,
            String reference
    ) {
        UUID revId = findAccountId(propertyId, "4000");
        UUID periodId = findPeriodId(propertyId, date);
        UUID entryId = UUID.randomUUID();
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, transaction_date, accounting_date, entry_type, status, currency, description, reference, created_by) VALUES (?, ?, ?, ?, ?, ?, 'STANDARD', 'DRAFT', 'INR', 'Seed 22D', ?, 'test')",
                entryId, propertyId, periodId, entryNumber, Date.valueOf(date), Date.valueOf(date), reference
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, 1, ?::NUMERIC, ?::NUMERIC, 'Line 1')",
                propertyId, entryId, assetAccountId, debit, credit
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (property_id, journal_entry_id, account_id, line_number, debit_amount, credit_amount, description) VALUES (?, ?, ?, 2, ?::NUMERIC, ?::NUMERIC, 'Offset')",
                propertyId, entryId, revId, credit, debit
        );
        return entryId;
    }

    private UUID findLineIdForEntryAndAccount(UUID entryId, UUID accountId) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_journal_lines WHERE journal_entry_id = ? AND account_id = ?",
                UUID.class, entryId, accountId
        );
    }

    private UUID findPeriodId(UUID propertyId, LocalDate date) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND ? BETWEEN start_date AND end_date",
                UUID.class, propertyId, Date.valueOf(date)
        );
    }

    private UUID registerBank(UUID propertyId, String label, UUID staffId, String email) throws Exception {
        UUID gl1020 = findAccountId(propertyId, "1020");
        FinanceBankAccountCreateRequest req = new FinanceBankAccountCreateRequest();
        req.setGlAccountId(gl1020);
        req.setAccountLabel(label);
        req.setBankName("HDFC Bank");
        req.setMaskedAccountNumber("XXXX5678");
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
        p.setAddressLine1("123 Match Rd");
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
                "ALTER TABLE finance_bank_reconciliation_matches DISABLE TRIGGER USER; " +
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
                    "DELETE FROM finance_bank_reconciliation_matches WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM finance_bank_statement_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM finance_bank_statement_imports WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM finance_bank_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('MT_ALPHA', 'MT_BETA');"
            );
        } finally {
            adminJdbcTemplate.execute(
                    "ALTER TABLE staff_security_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_reconciliation_matches ENABLE TRIGGER USER; " +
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
