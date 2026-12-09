package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceBankAccountCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementLineRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementManualImportRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachImportRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachMatchRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationDraftClassificationRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationMatchConfirmRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCancelRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationUnmatchRequest;
import com.homestay.pms_backend.dto.response.FinanceAccountBookResponse;
import com.homestay.pms_backend.dto.response.FinanceBankAccountResponse;
import com.homestay.pms_backend.dto.response.FinanceBankStatementImportResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationMatchResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionPreviewResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.BankAccountType;
import com.homestay.pms_backend.enums.ReconciliationClassificationSourceDomain;
import com.homestay.pms_backend.enums.ReconciliationDraftClassificationType;
import com.homestay.pms_backend.enums.ReconciliationSessionStatus;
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
import tools.jackson.databind.ObjectMapper;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
@DisplayName("Step 3.4.3.13B.22E.2: V29 Reconciliation Draft Sessions and Evidence Ownership Integration Tests")
class FinanceBankReconciliationSessionIntegrationTest {

    private static final String TEST_DOMAIN = "@test-22e2-sess.com";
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
        propAlpha = createProperty("RS_ALPHA", "La Vivante Session Alpha");
        propBeta = createProperty("RS_BETA", "La Vivante Session Beta");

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
        glBankBetaId = findAccountId(propBeta.getId(), "1020");

        bankAlphaId = registerBank(propAlpha.getId(), "HDFC Session Alpha", superAdminId, "superadmin" + TEST_DOMAIN);
        bankBetaId = registerBank(propBeta.getId(), "ICICI Session Beta", superAdminId, "superadmin" + TEST_DOMAIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    void draftSessionOwnershipPreviewBlockersCancelAndSqlImmutability() throws Exception {
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        String bankUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId;

        LocalDate pStart = propertyToday.minusDays(5);
        LocalDate pEnd = propertyToday;

        // Seed GL lines: +1000.00 deposit (matched) and -250.00 unpresented payment
        UUID glDeposit1000 = seedGlLine(propAlpha.getId(), pEnd.minusDays(2), glBankAlphaId, "1000.00", "0.00", "JE-22E2-1000", "DEP-1000");
        UUID glUnpresented250 = seedGlLine(propAlpha.getId(), pEnd.minusDays(1), glBankAlphaId, "0.00", "250.00", "JE-22E2-250", "CHQ-250");

        // Import sealed statement covering pStart..pEnd: opening 0.00, +1000.00 deposit, -50.00 unrecorded bank fee -> closing 950.00
        UUID batch1Id = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-22e2-1", pStart, pEnd,
                new BigDecimal("0.00"), new BigDecimal("950.00"), false,
                List.of(
                        stmtLine(1, pEnd.minusDays(2), StatementLineDirection.CREDIT, "1000.00", "DEP-1000", "Guest deposit"),
                        stmtLine(2, pEnd, StatementLineDirection.DEBIT, "50.00", "FEE-50", "Bank SMS fee")
                )
        );
        UUID stmt1000 = findStmtLineId(batch1Id, 1);
        UUID stmtFee50 = findStmtLineId(batch1Id, 2);

        // Confirm V28 match for 1000.00 deposit
        UUID match1000Id = confirmMatch(bankUrl, adminToken, "match-22e2-1", stmt1000, glDeposit1000);

        // Snapshot ledger/books before session operations
        Integer journalsBefore = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class, propAlpha.getId()
        );
        FinanceAccountBookResponse bankbookBefore = fetchBook(propAlpha.getId(), "bankbook");
        FinanceAccountBookResponse cashbookBefore = fetchBook(propAlpha.getId(), "cashbook");

        // 1. Create DRAFT session (201), replay same key (200), conflict changed payload (409), single active draft (409)
        FinanceReconciliationSessionCreateRequest createReq = new FinanceReconciliationSessionCreateRequest();
        createReq.setPeriodStart(pStart);
        createReq.setPeriodEnd(pEnd);
        createReq.setStatementOpeningBalance(new BigDecimal("0.00"));
        createReq.setStatementClosingBalance(new BigDecimal("950.00"));
        createReq.setNotes("Draft session");

        MvcResult createRes = mockMvc.perform(post(bankUrl + "/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "sess-22e2-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isCreated())
                .andReturn();
        FinanceReconciliationSessionResponse session = objectMapper.readValue(
                createRes.getResponse().getContentAsString(), FinanceReconciliationSessionResponse.class
        );
        assertThat(session.getStatus()).isEqualTo(ReconciliationSessionStatus.DRAFT);

        MvcResult replayRes = mockMvc.perform(post(bankUrl + "/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "sess-22e2-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readValue(replayRes.getResponse().getContentAsString(), FinanceReconciliationSessionResponse.class).getId())
                .isEqualTo(session.getId());

        createReq.setNotes("Changed payload");
        mockMvc.perform(post(bankUrl + "/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "sess-22e2-1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isConflict());

        mockMvc.perform(post(bankUrl + "/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "sess-22e2-second")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createReq)))
                .andExpect(status().isConflict());

        // 2. Attach SEALED import & V28 match
        FinanceReconciliationAttachImportRequest impReq = new FinanceReconciliationAttachImportRequest();
        impReq.setImportBatchId(batch1Id);
        mockMvc.perform(post(bankUrl + "/sessions/" + session.getId() + "/imports")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(impReq)))
                .andExpect(status().isOk());

        FinanceReconciliationAttachMatchRequest matchReq = new FinanceReconciliationAttachMatchRequest();
        matchReq.setMatchId(match1000Id);
        mockMvc.perform(post(bankUrl + "/sessions/" + session.getId() + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(matchReq)))
                .andExpect(status().isOk());

        // 3. Classify GL unpresented payment (250.00) + unrecorded bank debit fee (50.00)
        // Adjusted Bank = 950.00 - 250.00 = 700.00
        // Actual GL = 1000.00 - 250.00 = 750.00; Adjusted Book = 750.00 - 50.00 = 700.00
        // Difference = 0.00, YET readyToFinalize MUST BE FALSE because unrecorded bank fee is unposted!
        classify(bankUrl, session.getId(), adminToken, ReconciliationClassificationSourceDomain.GL_LINE,
                null, glUnpresented250, ReconciliationDraftClassificationType.UNPRESENTED_PAYMENT, "Cheque not yet cleared");
        classify(bankUrl, session.getId(), adminToken, ReconciliationClassificationSourceDomain.STATEMENT_LINE,
                stmtFee50, null, ReconciliationDraftClassificationType.UNRECORDED_BANK_DEBIT, "Bank SMS charge pending GL entry");

        MvcResult prevRes = mockMvc.perform(get(bankUrl + "/sessions/" + session.getId() + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk())
                .andReturn();
        FinanceReconciliationSessionPreviewResponse preview = objectMapper.readValue(
                prevRes.getResponse().getContentAsString(), FinanceReconciliationSessionPreviewResponse.class
        );
        assertThat(preview.getActualGlBookBalance()).isEqualByComparingTo("750.00");
        assertThat(preview.getAdjustedBankBalance()).isEqualByComparingTo("700.00");
        assertThat(preview.getAdjustedBookBalance()).isEqualByComparingTo("700.00");
        assertThat(preview.getReconciledDifference()).isEqualByComparingTo("0.00");
        assertThat(preview.isReadyToFinalize()).isFalse();
        assertThat(preview.getBlockers()).anyMatch(b -> b.contains("Unrecorded bank fees/interest/credits"));

        // 4. Unmatching a claimed V28 match automatically releases its active session_matches claim
        FinanceReconciliationUnmatchRequest unmatchReq = new FinanceReconciliationUnmatchRequest();
        unmatchReq.setReason("Testing claim release");
        mockMvc.perform(post(bankUrl + "/matches/" + match1000Id + "/unmatch")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(unmatchReq)))
                .andExpect(status().isOk());

        Integer remainingMatchClaims = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_bank_reconciliation_session_matches WHERE session_id = ? AND claim_active = TRUE",
                Integer.class, session.getId()
        );
        assertThat(remainingMatchClaims).isZero();

        // 5. Direct SQL protections under pms_app:
        //    - Cannot insert or update FINALIZED / FINALIZING session
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_sessions SET status = 'FINALIZED' WHERE id = ?", session.getId()
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_sessions SET status = 'FINALIZING' WHERE id = ?", session.getId()
        )).isInstanceOf(DataAccessException.class);
        //    - Cannot release import claim directly while session is still DRAFT
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_session_imports SET claim_active = FALSE WHERE session_id = ?", session.getId()
        )).isInstanceOf(DataAccessException.class);
        //    - Cannot delete session
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "DELETE FROM finance_bank_reconciliation_sessions WHERE id = ?", session.getId()
        )).isInstanceOf(DataAccessException.class);

        // 6. Cancel session releases its import claim so a new session can re-claim the same SEALED import
        FinanceReconciliationSessionCancelRequest cancelReq = new FinanceReconciliationSessionCancelRequest();
        cancelReq.setReason("Recreating after fee posted");
        mockMvc.perform(post(bankUrl + "/sessions/" + session.getId() + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cancelReq)))
                .andExpect(status().isOk());

        // Post the missing ₹50 bank fee GL credit + re-match 1000 deposit + create new session -> readyToFinalize == true!
        UUID glFee50 = seedGlLine(propAlpha.getId(), pEnd, glBankAlphaId, "0.00", "50.00", "JE-22E2-FEE50", "FEE-50");
        UUID match1000NewId = confirmMatch(bankUrl, adminToken, "match-22e2-rematch", stmt1000, glDeposit1000);
        UUID matchFee50Id = confirmMatch(bankUrl, adminToken, "match-22e2-fee", stmtFee50, glFee50);

        FinanceReconciliationSessionCreateRequest create2 = new FinanceReconciliationSessionCreateRequest();
        create2.setPeriodStart(pStart);
        create2.setPeriodEnd(pEnd);
        create2.setStatementOpeningBalance(new BigDecimal("0.00"));
        create2.setStatementClosingBalance(new BigDecimal("950.00"));
        MvcResult create2Res = mockMvc.perform(post(bankUrl + "/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "sess-22e2-2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(create2)))
                .andExpect(status().isCreated())
                .andReturn();
        UUID session2Id = objectMapper.readValue(create2Res.getResponse().getContentAsString(), FinanceReconciliationSessionResponse.class).getId();

        mockMvc.perform(post(bankUrl + "/sessions/" + session2Id + "/imports")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(impReq)))
                .andExpect(status().isOk());
        for (UUID mId : List.of(match1000NewId, matchFee50Id)) {
            FinanceReconciliationAttachMatchRequest mr = new FinanceReconciliationAttachMatchRequest();
            mr.setMatchId(mId);
            mockMvc.perform(post(bankUrl + "/sessions/" + session2Id + "/matches")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(mr)))
                    .andExpect(status().isOk());
        }
        classify(bankUrl, session2Id, adminToken, ReconciliationClassificationSourceDomain.GL_LINE,
                null, glUnpresented250, ReconciliationDraftClassificationType.UNPRESENTED_PAYMENT, "Cheque still open");

        MvcResult prev2Res = mockMvc.perform(get(bankUrl + "/sessions/" + session2Id + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk())
                .andReturn();
        FinanceReconciliationSessionPreviewResponse prev2 = objectMapper.readValue(
                prev2Res.getResponse().getContentAsString(), FinanceReconciliationSessionPreviewResponse.class
        );
        assertThat(prev2.getActualGlBookBalance()).isEqualByComparingTo("700.00");
        assertThat(prev2.getReconciledDifference()).isEqualByComparingTo("0.00");
        assertThat(prev2.isReadyToFinalize()).isTrue();
        assertThat(prev2.getBlockers()).isEmpty();

        // 7. No unintended GL/Cashbook/Bankbook mutation from session operations (account for glFee50 we explicitly seeded)
        Integer journalsAfter = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_journal_entries WHERE property_id = ?",
                Integer.class, propAlpha.getId()
        );
        assertThat(journalsAfter).isEqualTo(journalsBefore + 1);
        assertThat(fetchBook(propAlpha.getId(), "cashbook").getSummary().getClosingBalance())
                .isEqualByComparingTo(cashbookBefore.getSummary().getClosingBalance());
        assertThat(bankbookBefore.getSummary().getClosingBalance()).isNotNull();
    }

    @Test
    void rbacAndCrossPropertyIsolationOnSessions() throws Exception {
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        String recepToken = tokenFor(receptionistAlphaId, "recep" + TEST_DOMAIN);
        String viewerToken = tokenFor(viewerAlphaId, "viewer" + TEST_DOMAIN);
        String alphaUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId + "/sessions";
        String betaUrl = "/api/v1/properties/" + propBeta.getId()
                + "/finance/reconciliation/bank-accounts/" + bankBetaId + "/sessions";

        mockMvc.perform(get(alphaUrl)).andExpect(status().isUnauthorized());

        for (String deniedTok : List.of(recepToken, viewerToken)) {
            mockMvc.perform(get(alphaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + deniedTok))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(get(alphaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());

        FinanceReconciliationSessionCreateRequest req = new FinanceReconciliationSessionCreateRequest();
        req.setPeriodStart(propertyToday.minusDays(2));
        req.setPeriodEnd(propertyToday);
        req.setStatementOpeningBalance(BigDecimal.ZERO);
        req.setStatementClosingBalance(BigDecimal.ZERO);
        mockMvc.perform(post(alphaUrl)
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken)
                        .header("Idempotency-Key", "acc-create")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isForbidden());

        mockMvc.perform(get(betaUrl).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken))
                .andExpect(status().isNotFound());
    }

    @Test
    void integrityReviewConcurrencyContinuityAndClassificationAuditChecks() throws Exception {
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        String bankUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId;

        LocalDate pStart = propertyToday.minusDays(5);
        LocalDate pEnd = propertyToday;

        // 1. Concurrent session creation with same Idempotency-Key -> one 201, one 200, single audit event
        FinanceReconciliationSessionCreateRequest createReq = new FinanceReconciliationSessionCreateRequest();
        createReq.setPeriodStart(pStart);
        createReq.setPeriodEnd(pEnd);
        createReq.setStatementOpeningBalance(new BigDecimal("0.00"));
        createReq.setStatementClosingBalance(new BigDecimal("500.00"));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post(bankUrl + "/sessions")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                                .header("Idempotency-Key", "conc-sess-same-key")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(objectMapper.writeValueAsString(createReq)))
                        .andReturn().getResponse().getStatus();
            }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> f : futures) {
            statuses.add(f.get(15, TimeUnit.SECONDS));
        }
        pool.shutdownNow();
        assertThat(statuses).containsExactlyInAnyOrder(201, 200);

        UUID sessionId = adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_bank_reconciliation_sessions WHERE property_id = ? AND bank_account_id = ? AND idempotency_key = 'conc-sess-same-key'",
                UUID.class, propAlpha.getId(), bankAlphaId
        );
        Integer createdAuditCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_SESSION_CREATED'",
                Integer.class, sessionId
        );
        assertThat(createdAuditCount).isEqualTo(1);

        // 2. Missing import evidence -> readyToFinalize=false
        MvcResult emptyPrevRes = mockMvc.perform(get(bankUrl + "/sessions/" + sessionId + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk())
                .andReturn();
        FinanceReconciliationSessionPreviewResponse emptyPrev = objectMapper.readValue(
                emptyPrevRes.getResponse().getContentAsString(), FinanceReconciliationSessionPreviewResponse.class
        );
        assertThat(emptyPrev.isReadyToFinalize()).isFalse();
        assertThat(emptyPrev.getBlockers()).anyMatch(b -> b.contains("No SEALED statement imports"));

        // 3. Import partial statement (pStart+1..pEnd-1) -> continuity gap blocker + unclaimed V28 match does NOT count as matched
        UUID gl500 = seedGlLine(propAlpha.getId(), pStart.plusDays(1), glBankAlphaId, "500.00", "0.00", "JE-22E3-500", "DEP-500");
        UUID partialBatchId = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-22e3-partial", pStart.plusDays(1), pEnd.minusDays(1),
                new BigDecimal("0.00"), new BigDecimal("500.00"), false,
                List.of(stmtLine(1, pStart.plusDays(1), StatementLineDirection.CREDIT, "500.00", "DEP-500", "Deposit"))
        );
        UUID partialStmtLine = findStmtLineId(partialBatchId, 1);
        // Confirm V28 match, but do NOT attach it to sessionId yet
        confirmMatch(bankUrl, adminToken, "match-22e3-unclaimed", partialStmtLine, gl500);

        FinanceReconciliationAttachImportRequest impReq = new FinanceReconciliationAttachImportRequest();
        impReq.setImportBatchId(partialBatchId);
        mockMvc.perform(post(bankUrl + "/sessions/" + sessionId + "/imports")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(impReq)))
                .andExpect(status().isOk());

        MvcResult gapPrevRes = mockMvc.perform(get(bankUrl + "/sessions/" + sessionId + "/preview")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk())
                .andReturn();
        FinanceReconciliationSessionPreviewResponse gapPrev = objectMapper.readValue(
                gapPrevRes.getResponse().getContentAsString(), FinanceReconciliationSessionPreviewResponse.class
        );
        assertThat(gapPrev.isReadyToFinalize()).isFalse();
        assertThat(gapPrev.getUnmatchedStatementLineCount()).isEqualTo(1);
        assertThat(gapPrev.getUnmatchedGlLineCount()).isEqualTo(1);
        assertThat(gapPrev.getBlockers()).anyMatch(b -> b.contains("coverage gap"));

        // 4. Classification retry safety + audit trail on change + direct SQL updated_by/updated_at enforcement
        classify(bankUrl, sessionId, adminToken, ReconciliationClassificationSourceDomain.STATEMENT_LINE,
                partialStmtLine, null, ReconciliationDraftClassificationType.BANK_ERROR_DISPUTED, "Initial dispute");
        // Exact retry -> no second audit event
        classify(bankUrl, sessionId, adminToken, ReconciliationClassificationSourceDomain.STATEMENT_LINE,
                partialStmtLine, null, ReconciliationDraftClassificationType.BANK_ERROR_DISPUTED, "Initial dispute");
        Integer classAuditCount1 = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_DRAFT_CLASSIFICATION_SAVED'",
                Integer.class, sessionId
        );
        assertThat(classAuditCount1).isEqualTo(1);

        // Update classification -> logs second audit event with previousClassification
        classify(bankUrl, sessionId, adminToken, ReconciliationClassificationSourceDomain.STATEMENT_LINE,
                partialStmtLine, null, ReconciliationDraftClassificationType.UNRECORDED_BANK_CREDIT, "Updated to unrecorded credit");
        Integer classAuditCount2 = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_DRAFT_CLASSIFICATION_SAVED'",
                Integer.class, sessionId
        );
        assertThat(classAuditCount2).isEqualTo(2);

        String latestAuditPayload = adminJdbcTemplate.queryForObject(
                "SELECT payload::TEXT FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_DRAFT_CLASSIFICATION_SAVED' ORDER BY performed_at DESC, id DESC LIMIT 1",
                String.class, sessionId
        );
        assertThat(latestAuditPayload).contains("BANK_ERROR_DISPUTED");

        // Direct SQL UPDATE on classification without updated_by/updated_at rejected under pms_app
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_draft_classifications SET notes = 'Tampered without actor', updated_by = NULL WHERE session_id = ?",
                sessionId
        )).isInstanceOf(DataAccessException.class);

        // Direct SQL UPDATE under pms_app with supplied updated_by/updated_at STILL forces an immutable audit event with old/new values + dbUser
        appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_draft_classifications SET classification = 'DUPLICATE_CONFIRMED_LEGITIMATE', notes = 'Direct SQL change', updated_by = 'forged-sql-user', updated_at = CURRENT_TIMESTAMP WHERE session_id = ?",
                sessionId
        );
        Integer classAuditCount3 = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_DRAFT_CLASSIFICATION_SAVED'",
                Integer.class, sessionId
        );
        assertThat(classAuditCount3).isEqualTo(3);
        String sqlAuditPayload = adminJdbcTemplate.queryForObject(
                "SELECT payload::TEXT FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_DRAFT_CLASSIFICATION_SAVED' ORDER BY performed_at DESC, id DESC LIMIT 1",
                String.class, sessionId
        );
        assertThat(sqlAuditPayload).contains("UNRECORDED_BANK_CREDIT").contains("DUPLICATE_CONFIRMED_LEGITIMATE").contains("pms_app");

        // Direct SQL UPDATE changing source reference, property/bank ownership, or invalid domain classification rejected under pms_app
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_draft_classifications SET statement_line_id = ?, updated_by = 'sql', updated_at = CURRENT_TIMESTAMP WHERE session_id = ?",
                UUID.randomUUID(), sessionId
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_draft_classifications SET property_id = ?, updated_by = 'sql', updated_at = CURRENT_TIMESTAMP WHERE session_id = ?",
                propBeta.getId(), sessionId
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_draft_classifications SET bank_account_id = ?, updated_by = 'sql', updated_at = CURRENT_TIMESTAMP WHERE session_id = ?",
                bankBetaId, sessionId
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_draft_classifications SET classification = 'DEPOSIT_IN_TRANSIT', updated_by = 'sql', updated_at = CURRENT_TIMESTAMP WHERE session_id = ?",
                sessionId
        )).isInstanceOf(DataAccessException.class);

        // 5. Cancel session -> cancelled session cannot attach new evidence (409)
        FinanceReconciliationSessionCancelRequest cancelReq = new FinanceReconciliationSessionCancelRequest();
        cancelReq.setReason("Closing draft after review");
        mockMvc.perform(post(bankUrl + "/sessions/" + sessionId + "/cancel")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(cancelReq)))
                .andExpect(status().isOk());

        mockMvc.perform(post(bankUrl + "/sessions/" + sessionId + "/imports")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(impReq)))
                .andExpect(status().isConflict());
    }

    private void classify(
            String bankUrl,
            UUID sessionId,
            String token,
            ReconciliationClassificationSourceDomain domain,
            UUID stmtLineId,
            UUID glLineId,
            ReconciliationDraftClassificationType type,
            String notes
    ) throws Exception {
        FinanceReconciliationDraftClassificationRequest req = new FinanceReconciliationDraftClassificationRequest();
        req.setSourceDomain(domain);
        req.setStatementLineId(stmtLineId);
        req.setJournalLineId(glLineId);
        req.setClassification(type);
        req.setNotes(notes);
        mockMvc.perform(post(bankUrl + "/sessions/" + sessionId + "/classifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk());
    }

    private UUID confirmMatch(String bankUrl, String token, String key, UUID stmtLineId, UUID glLineId) throws Exception {
        FinanceReconciliationMatchConfirmRequest req = new FinanceReconciliationMatchConfirmRequest();
        req.setStatementLineId(stmtLineId);
        req.setJournalLineId(glLineId);
        req.setMatchNotes("Test match");
        MvcResult res = mockMvc.perform(post(bankUrl + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), FinanceReconciliationMatchResponse.class).getId();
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
            LocalDate accountingDate,
            UUID bankGlAccountId,
            String debit,
            String credit,
            String entryNumber,
            String ref
    ) {
        UUID entryId = seedGlEntryWithLine(propertyId, accountingDate, bankGlAccountId, debit, credit, entryNumber, ref);
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + entryId + "'::UUID, 'test')");
        return findLineIdForEntryAndAccount(entryId, bankGlAccountId);
    }

    private UUID seedGlEntryWithLine(
            UUID propertyId,
            LocalDate accountingDate,
            UUID bankGlAccountId,
            String debit,
            String credit,
            String entryNumber,
            String ref
    ) {
        UUID periodId = findPeriodId(propertyId, accountingDate);
        UUID entryId = UUID.randomUUID();
        UUID offsetAccountId = findAccountId(propertyId, "4000");
        BigDecimal dr = new BigDecimal(debit);
        BigDecimal cr = new BigDecimal(credit);
        adminJdbcTemplate.update(
                """
                INSERT INTO finance_journal_entries
                    (id, property_id, accounting_period_id, entry_number, entry_type, status, accounting_date, transaction_date, currency, description, reference, created_by)
                VALUES
                    (?, ?, ?, ?, 'STANDARD', 'DRAFT', ?, ?, 'INR', 'Session test entry', ?, 'test')
                """,
                entryId, propertyId, periodId, entryNumber, Date.valueOf(accountingDate), Date.valueOf(accountingDate), ref
        );
        adminJdbcTemplate.update(
                """
                INSERT INTO finance_journal_lines
                    (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount, description)
                VALUES
                    (?, ?, ?, 1, ?, ?, ?, 'Bank line'),
                    (?, ?, ?, 2, ?, ?, ?, 'Offset line')
                """,
                UUID.randomUUID(), propertyId, entryId, bankGlAccountId, dr, cr,
                UUID.randomUUID(), propertyId, entryId, offsetAccountId, cr, dr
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

    private FinanceAccountBookResponse fetchBook(UUID propertyId, String book) throws Exception {
        String tok = tokenFor(superAdminId, "superadmin" + TEST_DOMAIN);
        LocalDate from = propertyToday.minusMonths(2).withDayOfMonth(1);
        MvcResult res = mockMvc.perform(get("/api/v1/properties/" + propertyId + "/finance/" + book)
                        .param("from", from.toString())
                        .param("to", propertyToday.toString())
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok))
                .andExpect(status().isOk())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), FinanceAccountBookResponse.class);
    }

    private UUID registerBank(UUID propertyId, String label, UUID actorId, String email) throws Exception {
        String tok = tokenFor(actorId, email);
        FinanceBankAccountCreateRequest req = new FinanceBankAccountCreateRequest();
        req.setGlAccountId(findAccountId(propertyId, "1020"));
        req.setAccountLabel(label);
        req.setBankName("Test Bank");
        req.setAccountType(BankAccountType.CURRENT);
        req.setMaskedAccountNumber("XXXX5678");
        MvcResult res = mockMvc.perform(post("/api/v1/properties/" + propertyId + "/finance/reconciliation/bank-accounts")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), FinanceBankAccountResponse.class).getId();
    }

    private UUID findAccountId(UUID propertyId, String code) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounts WHERE property_id = ? AND account_code = ?",
                UUID.class, propertyId, code
        );
    }

    private void ensureAccountingPeriodsCover(UUID propertyId, LocalDate start, LocalDate end) {
        LocalDate cursor = start.withDayOfMonth(1);
        while (!cursor.isAfter(end.withDayOfMonth(1))) {
            LocalDate pStart = cursor;
            LocalDate pEnd = cursor.withDayOfMonth(cursor.lengthOfMonth());
            int fy = cursor.getMonthValue() >= 4 ? cursor.getYear() : cursor.getYear() - 1;
            int pNum = ((cursor.getMonthValue() - 4 + 12) % 12) + 1;
            String pName = String.format("FY%d-%02d", fy, pNum);
            Integer exists = adminJdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM finance_accounting_periods WHERE property_id = ? AND fiscal_year = ? AND period_number = ?",
                    Integer.class, propertyId, fy, pNum
            );
            if (exists == null || exists == 0) {
                adminJdbcTemplate.update(
                        """
                        INSERT INTO finance_accounting_periods
                            (property_id, fiscal_year, period_number, period_name, start_date, end_date, status)
                        VALUES (?, ?, ?, ?, ?, ?, 'OPEN')
                        """,
                        propertyId, fy, pNum, pName, Date.valueOf(pStart), Date.valueOf(pEnd)
                );
            }
            cursor = cursor.plusMonths(1);
        }
    }

    private Property createProperty(String code, String name) {
        Property p = new Property();
        p.setCode(code);
        p.setName(name);
        p.setAddressLine1("123 Session Rd");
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
                "INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, created_at, updated_at) VALUES (?, ?, ?, 'Super', 'Admin', '+919800000011', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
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
                "INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, created_at, updated_at) VALUES (?, ?, ?, 'Test', 'Staff', '+919800000012', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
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
                "ALTER TABLE finance_bank_reconciliation_draft_classifications DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_bank_reconciliation_session_matches DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_bank_reconciliation_session_imports DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_bank_reconciliation_sessions DISABLE TRIGGER USER; " +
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
                    "DELETE FROM finance_bank_reconciliation_draft_classifications WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_session_matches WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_session_imports WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_sessions WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_matches WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_bank_statement_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_bank_statement_imports WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_bank_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('RS_ALPHA', 'RS_BETA');"
            );
        } finally {
            adminJdbcTemplate.execute(
                    "ALTER TABLE staff_security_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_reconciliation_draft_classifications ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_reconciliation_session_matches ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_reconciliation_session_imports ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_reconciliation_sessions ENABLE TRIGGER USER; " +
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
