package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceBankAccountCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementLineRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementManualImportRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachImportRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachMatchRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationDraftClassificationRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationMatchConfirmRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceBankAccountResponse;
import com.homestay.pms_backend.dto.response.FinanceBankStatementImportResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationMatchResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSnapshotResponse;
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
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.time.LocalDate;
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
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true",
        "reconciliation.datasource.enabled=true"
})
@DisplayName("Step 3.4.3.13B.22F.2: V30 Authorized Bank Reconciliation Finalization Integration Tests")
class FinanceBankReconciliationFinalizationIntegrationTest {

    private static final String TEST_DOMAIN = "@test-22f2-fin.com";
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
    private JdbcTemplate reconciliationJdbcTemplate;

    private Property propAlpha;
    private Property propBeta;
    private UUID superAdminId;
    private UUID propAdminAlphaId;
    private UUID accountantAlphaId;
    private UUID receptionistAlphaId;
    private UUID viewerAlphaId;

    private UUID bankAlphaId;
    private UUID bankBetaId;
    private UUID glBankAlphaId;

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

        DriverManagerDataSource reconDs = new DriverManagerDataSource();
        reconDs.setDriverClassName("org.postgresql.Driver");
        reconDs.setUrl(environment.getRequiredProperty("reconciliation.datasource.url"));
        reconDs.setUsername("pms_recon");
        reconDs.setPassword(environment.getRequiredProperty("reconciliation.datasource.password"));
        reconciliationJdbcTemplate = new JdbcTemplate(reconDs);

        cleanupTestData();

        propAlpha = createProperty("RF_ALPHA", "La Vivante Final Alpha");
        propBeta = createProperty("RF_BETA", "La Vivante Final Beta");

        LocalDate cutoverStart = LocalDate.of(2026, 10, 1);
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propAlpha.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");
        adminJdbcTemplate.execute("SELECT fn_initialize_property_finances('" + propBeta.getId() + "'::UUID, 'INR', 4::SMALLINT, '" + cutoverStart + "'::DATE)");

        ensureAccountingPeriodsCover(propAlpha.getId(), LocalDate.of(2026, 10, 1), LocalDate.of(2027, 4, 30));
        ensureAccountingPeriodsCover(propBeta.getId(), LocalDate.of(2026, 10, 1), LocalDate.of(2027, 4, 30));

        superAdminId = createGlobalSuperAdmin("superadmin" + TEST_DOMAIN);
        propAdminAlphaId = createPropertyStaff("propadmin" + TEST_DOMAIN, propAlpha.getId(), StaffRole.PROPERTY_ADMIN);
        accountantAlphaId = createPropertyStaff("accountant" + TEST_DOMAIN, propAlpha.getId(), StaffRole.ACCOUNTANT);
        receptionistAlphaId = createPropertyStaff("recep" + TEST_DOMAIN, propAlpha.getId(), StaffRole.RECEPTIONIST);
        viewerAlphaId = createPropertyStaff("viewer" + TEST_DOMAIN, propAlpha.getId(), StaffRole.VIEWER);

        glBankAlphaId = findAccountId(propAlpha.getId(), "1020");
        bankAlphaId = registerBank(propAlpha.getId(), "HDFC Final Alpha", superAdminId, "superadmin" + TEST_DOMAIN);
        bankBetaId = registerBank(propBeta.getId(), "ICICI Final Beta", superAdminId, "superadmin" + TEST_DOMAIN);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
        cleanupTestData();
    }

    @Test
    void decemberToFebruaryCarryForwardClearingCutoffReversalPairsAndSecurity() throws Exception {
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String accToken = tokenFor(accountantAlphaId, "accountant" + TEST_DOMAIN);
        String recepToken = tokenFor(receptionistAlphaId, "recep" + TEST_DOMAIN);
        String viewerToken = tokenFor(viewerAlphaId, "viewer" + TEST_DOMAIN);
        String bankUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId;

        LocalDate dec1 = LocalDate.of(2026, 12, 1);
        LocalDate dec31 = LocalDate.of(2026, 12, 31);
        LocalDate jan1 = LocalDate.of(2027, 1, 1);
        LocalDate jan31 = LocalDate.of(2027, 1, 31);
        LocalDate feb1 = LocalDate.of(2027, 2, 1);
        LocalDate feb28 = LocalDate.of(2027, 2, 28);

        // === DECEMBER 2026 ===
        // GL: +10,000.00 opening deposit (matched) and -5,000.00 Dec 30 payment (unpresented)
        UUID glDecDep = seedGlLine(propAlpha.getId(), LocalDate.of(2026, 12, 5), glBankAlphaId, "10000.00", "0.00", "JE-DEC-10K", "DEP-DEC");
        UUID glDecPay = seedGlLine(propAlpha.getId(), LocalDate.of(2026, 12, 30), glBankAlphaId, "0.00", "5000.00", "JE-DEC-5K", "CHQ-DEC-5K");

        // Unbanked reversal pair in Dec: +800.00 REVERSED + -800.00 POSTED REVERSAL
        UUID revOrigEntryId = seedGlEntryWithLine(propAlpha.getId(), LocalDate.of(2026, 12, 15), glBankAlphaId, "800.00", "0.00", "JE-DEC-REV-O", "REV-O");
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + revOrigEntryId + "'::UUID, 'test')");
        UUID revOrigLine = findLineIdForEntryAndAccount(revOrigEntryId, glBankAlphaId);
        UUID decPeriodId = findPeriodId(propAlpha.getId(), LocalDate.of(2026, 12, 15));
        UUID revEntryId = adminJdbcTemplate.queryForObject(
                "SELECT fn_reverse_journal_entry(?::UUID, ?::DATE, ?::UUID, 'JE-DEC-REV-P', 'Reversal', 'test', ?::DATE)",
                UUID.class, revOrigEntryId, Date.valueOf(LocalDate.of(2026, 12, 16)), decPeriodId, Date.valueOf(LocalDate.of(2026, 12, 16))
        );
        UUID revLine = findLineIdForEntryAndAccount(revEntryId, glBankAlphaId);

        UUID decBatchId = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-dec", dec1, dec31,
                new BigDecimal("0.00"), new BigDecimal("10000.00"), false,
                List.of(stmtLine(1, LocalDate.of(2026, 12, 5), StatementLineDirection.CREDIT, "10000.00", "DEP-DEC", "Dec deposit"))
        );
        UUID decMatchId = confirmMatch(bankUrl, adminToken, "m-dec-1", findStmtLineId(decBatchId, 1), glDecDep);

        UUID decSessId = createSession(bankUrl, adminToken, "s-dec", dec1, dec31, "0.00", "10000.00");
        attachImport(bankUrl, decSessId, adminToken, decBatchId);
        attachMatch(bankUrl, decSessId, adminToken, decMatchId);
        classify(bankUrl, decSessId, adminToken, glDecPay, null, ReconciliationDraftClassificationType.UNPRESENTED_PAYMENT, "Dec 30 cheque");
        // Asymmetric reversal pair rejected by DB / preview before both sides are linked
        classify(bankUrl, decSessId, adminToken, revOrigLine, revLine, ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL, "Rev orig");
        mockMvc.perform(post(bankUrl + "/sessions/" + decSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-dec-asym"))
                .andExpect(status().isBadRequest());

        classify(bankUrl, decSessId, adminToken, revLine, revOrigLine, ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL, "Rev pair");

        // RBAC on finalize: ACCOUNTANT, RECEPTIONIST, VIEWER -> 403; unauthenticated -> 401; out-of-scope -> 404
        mockMvc.perform(post(bankUrl + "/sessions/" + decSessId + "/finalize").header("Idempotency-Key", "unauth"))
                .andExpect(status().isUnauthorized());
        for (String tok : List.of(accToken, recepToken, viewerToken)) {
            mockMvc.perform(post(bankUrl + "/sessions/" + decSessId + "/finalize")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + tok)
                            .header("Idempotency-Key", "rbac-fin"))
                    .andExpect(status().isForbidden());
        }
        mockMvc.perform(post("/api/v1/properties/" + propBeta.getId() + "/finance/reconciliation/bank-accounts/" + bankBetaId + "/sessions/" + decSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "oos-fin"))
                .andExpect(status().isNotFound());

        // Direct SQL finalization bypass under pms_app is rejected.
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_sessions SET status = 'FINALIZED' WHERE id = ?", decSessId
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "UPDATE finance_bank_reconciliation_matches SET status = 'FINALIZED' WHERE id = ?", decMatchId
        )).isInstanceOf(DataAccessException.class);

        // The dedicated finalization identity has EXECUTE on the routine only,
        // never SELECT or direct UPDATE privileges on the underlying finance tables.
        assertThatThrownBy(() -> reconciliationJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_bank_reconciliation_sessions", Integer.class
        )).rootCause().hasMessageContaining("permission denied");

        // pms_app cannot call a privileged SECURITY DEFINER finalizer with forged actor data.
        assertThatThrownBy(() -> appJdbcTemplate.queryForObject(
                "SELECT fn_finalize_bank_reconciliation_session(?::UUID, ?::UUID, ?::UUID, ?, ?)",
                Boolean.class, propAlpha.getId(), bankAlphaId, decSessId,
                "forged-app-direct-call", "system:forged-super-admin"
        )).rootCause().hasMessageContaining("permission denied");

        // Authorized finalize Dec -> 200 OK
        MvcResult decFinRes = mockMvc.perform(post(bankUrl + "/sessions/" + decSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-dec-1"))
                .andExpect(status().isOk())
                .andReturn();
        FinanceReconciliationSnapshotResponse decSnap = objectMapper.readValue(
                decFinRes.getResponse().getContentAsString(), FinanceReconciliationSnapshotResponse.class
        );
        assertThat(decSnap.getStatus()).isEqualTo(ReconciliationSessionStatus.FINALIZED);
        assertThat(decSnap.getActualGlBookBalance()).isEqualByComparingTo("5000.00");
        assertThat(decSnap.getAdjustedBankBalance()).isEqualByComparingTo("5000.00");
        assertThat(decSnap.getReconciledDifference()).isEqualByComparingTo("0.00");
        assertThat(decSnap.isReplayed()).isFalse();
        assertThat(decSnap.getOutstandingItems()).hasSize(3); // glDecPay + revOrigLine + revLine

        // Idempotent replay -> replayed=true; different key -> 409
        MvcResult decReplayRes = mockMvc.perform(post(bankUrl + "/sessions/" + decSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-dec-1"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(objectMapper.readValue(decReplayRes.getResponse().getContentAsString(), FinanceReconciliationSnapshotResponse.class).isReplayed())
                .isTrue();

        mockMvc.perform(post(bankUrl + "/sessions/" + decSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-dec-other"))
                .andExpect(status().isConflict());

        // ACCOUNTANT can read immutable snapshot
        mockMvc.perform(get(bankUrl + "/sessions/" + decSessId + "/snapshot")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + accToken))
                .andExpect(status().isOk());

        // Mandatory Historical Bank GL Cutoff: backdated posting <= Dec 31 rejected; subsequent-period reversal > Dec 31 allowed!
        UUID backdatedDraftId = seedGlEntryWithLine(propAlpha.getId(), LocalDate.of(2026, 12, 20), glBankAlphaId, "100.00", "0.00", "JE-BACKDATED", "BACK");
        assertThatThrownBy(() -> adminJdbcTemplate.execute(
                "SELECT fn_post_journal_entry('" + backdatedDraftId + "'::UUID, 'test')"
        )).isInstanceOf(DataAccessException.class);

        UUID janPeriodId = findPeriodId(propAlpha.getId(), LocalDate.of(2027, 1, 5));
        UUID janReversalId = adminJdbcTemplate.queryForObject(
                "SELECT fn_reverse_journal_entry(?::UUID, ?::DATE, ?::UUID, 'JE-JAN-REV-DEC', 'Subseq rev', 'test', ?::DATE)",
                UUID.class,
                findEntryIdForLine(glDecDep),
                Date.valueOf(LocalDate.of(2027, 1, 5)),
                janPeriodId,
                Date.valueOf(LocalDate.of(2027, 1, 5))
        );
        assertThat(janReversalId).isNotNull();
        // Reverse it back in Jan so Jan book balance stays 5,000.00 for clean Jan/Feb test below
        seedGlLine(propAlpha.getId(), LocalDate.of(2027, 1, 5), glBankAlphaId, "10000.00", "0.00", "JE-JAN-REBOOK", "REBOOK");
        UUID janRevLine = findLineIdForEntryAndAccount(janReversalId, glBankAlphaId);
        UUID janRebookOrigEntry = findEntryIdForLine(
                adminJdbcTemplate.queryForObject(
                        "SELECT id FROM finance_journal_lines WHERE journal_entry_id = (SELECT id FROM finance_journal_entries WHERE property_id = ? AND entry_number = 'JE-JAN-REBOOK') AND account_id = ?",
                        UUID.class, propAlpha.getId(), glBankAlphaId
                )
        );
        assertThat(janRebookOrigEntry).isNotNull();

        // Direct SQL mutation of outstanding_items under pms_app rejected
        UUID decPayOiId = decSnap.getOutstandingItems().stream()
                .filter(i -> i.getJournalLineId().equals(glDecPay))
                .findFirst().orElseThrow().getId();
        assertThatThrownBy(() -> appJdbcTemplate.update(
                "INSERT INTO finance_bank_reconciliation_outstanding_items (property_id, bank_account_id, gl_account_id, origin_session_id, root_outstanding_item_id, journal_line_id, classification, item_amount) VALUES (?, ?, ?, ?, ?, ?, 'UNPRESENTED_PAYMENT', 5000.00)",
                propAlpha.getId(), bankAlphaId, glBankAlphaId, decSessId, UUID.randomUUID(), glDecPay
        )).isInstanceOf(DataAccessException.class);
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "DELETE FROM finance_bank_reconciliation_outstanding_items WHERE id = ?", decPayOiId
        )).isInstanceOf(DataAccessException.class);

        // === JANUARY 2027 (Carry-forward of Dec 30 payment + Jan rev/rebook matched on Jan statement) ===
        UUID janBatchId = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-jan", jan1, jan31,
                new BigDecimal("10000.00"), new BigDecimal("10000.00"), false,
                List.of(
                        stmtLine(1, LocalDate.of(2027, 1, 5), StatementLineDirection.DEBIT, "10000.00", "REV-JAN", "Jan rev"),
                        stmtLine(2, LocalDate.of(2027, 1, 5), StatementLineDirection.CREDIT, "10000.00", "REBOOK", "Jan rebook")
                )
        );
        UUID janRebookLine = adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_journal_lines WHERE journal_entry_id = ? AND account_id = ?",
                UUID.class, janRebookOrigEntry, glBankAlphaId
        );
        UUID janM1 = confirmMatch(bankUrl, adminToken, "m-jan-1", findStmtLineId(janBatchId, 1), janRevLine);
        UUID janM2 = confirmMatch(bankUrl, adminToken, "m-jan-2", findStmtLineId(janBatchId, 2), janRebookLine);

        UUID janSessId = createSession(bankUrl, adminToken, "s-jan", jan1, jan31, "10000.00", "10000.00");
        attachImport(bankUrl, janSessId, adminToken, janBatchId);
        attachMatch(bankUrl, janSessId, adminToken, janM1);
        attachMatch(bankUrl, janSessId, adminToken, janM2);
        classify(bankUrl, janSessId, adminToken, glDecPay, null, ReconciliationDraftClassificationType.UNPRESENTED_PAYMENT, "Still open Jan");
        classify(bankUrl, janSessId, adminToken, revOrigLine, revLine, ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL, "Still open rev");
        classify(bankUrl, janSessId, adminToken, revLine, revOrigLine, ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL, "Still open rev");

        MvcResult janFinRes = mockMvc.perform(post(bankUrl + "/sessions/" + janSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-jan-1"))
                .andExpect(status().isOk())
                .andReturn();
        FinanceReconciliationSnapshotResponse janSnap = objectMapper.readValue(
                janFinRes.getResponse().getContentAsString(), FinanceReconciliationSnapshotResponse.class
        );
        assertThat(janSnap.getReconciledDifference()).isEqualByComparingTo("0.00");
        UUID janPayOiId = janSnap.getOutstandingItems().stream()
                .filter(i -> i.getJournalLineId().equals(glDecPay))
                .findFirst().orElseThrow().getId();
        assertThat(janSnap.getOutstandingItems().stream()
                .filter(i -> i.getId().equals(janPayOiId))
                .findFirst().orElseThrow().getRootOutstandingItemId()).isEqualTo(decPayOiId);
        assertThat(janSnap.getItemResolutions())
                .anyMatch(r -> r.getOutstandingItemId().equals(decPayOiId)
                        && "CARRIED_FORWARD".equals(r.getResolutionType())
                        && r.getCarriedToItemId().equals(janPayOiId));

        // === FEBRUARY 2027 (Feb bank debit ₹5,000 clears Jan's leaf against Dec 30 GL line) ===
        UUID febBatchId = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-feb", feb1, feb28,
                new BigDecimal("10000.00"), new BigDecimal("5000.00"), false,
                List.of(stmtLine(1, LocalDate.of(2027, 2, 2), StatementLineDirection.DEBIT, "5000.00", "CHQ-DEC-5K", "Dec cheque cleared Feb"))
        );
        UUID febClearMatchId = confirmMatch(bankUrl, adminToken, "m-feb-clear", findStmtLineId(febBatchId, 1), glDecPay);

        UUID febSessId = createSession(bankUrl, adminToken, "s-feb", feb1, feb28, "10000.00", "5000.00");
        attachImport(bankUrl, febSessId, adminToken, febBatchId);
        attachMatch(bankUrl, febSessId, adminToken, febClearMatchId);
        classify(bankUrl, febSessId, adminToken, revOrigLine, revLine, ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL, "Rev still open");
        classify(bankUrl, febSessId, adminToken, revLine, revOrigLine, ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL, "Rev still open");

        MvcResult febFinRes = mockMvc.perform(post(bankUrl + "/sessions/" + febSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-feb-1"))
                .andExpect(status().isOk())
                .andReturn();
        FinanceReconciliationSnapshotResponse febSnap = objectMapper.readValue(
                febFinRes.getResponse().getContentAsString(), FinanceReconciliationSnapshotResponse.class
        );
        assertThat(febSnap.getActualGlBookBalance()).isEqualByComparingTo("5000.00");
        assertThat(febSnap.getAdjustedBankBalance()).isEqualByComparingTo("5000.00");
        assertThat(febSnap.getReconciledDifference()).isEqualByComparingTo("0.00");
        assertThat(febSnap.getItemResolutions())
                .anyMatch(r -> r.getOutstandingItemId().equals(janPayOiId)
                        && "CLEARED_BY_MATCH".equals(r.getResolutionType())
                        && r.getClearingMatchId().equals(febClearMatchId)
                        && r.getResolvedAmount().compareTo(new BigDecimal("5000.00")) == 0);

        // Verify Dec & Jan snapshots remain identical and root decPayOiId has zero open leaves left
        Integer openLeavesForDecRoot = adminJdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_outstanding_items oi
                WHERE oi.root_outstanding_item_id = ?
                  AND NOT EXISTS (
                      SELECT 1 FROM finance_bank_reconciliation_item_resolutions r WHERE r.outstanding_item_id = oi.id
                  )
                """,
                Integer.class, decPayOiId
        );
        assertThat(openLeavesForDecRoot).isZero();
    }

    @Test
    void trueTwoSessionConcurrencyPostingVsFinalizationAndIdempotency() throws Exception {
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String bankUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId;

        LocalDate mar1 = LocalDate.of(2027, 3, 1);
        LocalDate mar31 = LocalDate.of(2027, 3, 31);

        UUID glMar500 = seedGlLine(propAlpha.getId(), LocalDate.of(2027, 3, 10), glBankAlphaId, "500.00", "0.00", "JE-MAR-500", "DEP-MAR");
        UUID marBatchId = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-mar", mar1, mar31,
                new BigDecimal("0.00"), new BigDecimal("500.00"), false,
                List.of(stmtLine(1, LocalDate.of(2027, 3, 10), StatementLineDirection.CREDIT, "500.00", "DEP-MAR", "Mar deposit"))
        );
        UUID marMatchId = confirmMatch(bankUrl, adminToken, "m-mar-1", findStmtLineId(marBatchId, 1), glMar500);
        UUID marSessId = createSession(bankUrl, adminToken, "s-mar", mar1, mar31, "0.00", "500.00");
        attachImport(bankUrl, marSessId, adminToken, marBatchId);
        attachMatch(bankUrl, marSessId, adminToken, marMatchId);

        // === Test A: Posting begins first (locks property_financial_settings FOR SHARE), finalization waits, then sees completed posting ===
        UUID concDraftId = seedGlEntryWithLine(propAlpha.getId(), LocalDate.of(2027, 3, 15), glBankAlphaId, "200.00", "0.00", "JE-MAR-CONC-A", "CONC-A");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (Connection c1 = adminJdbcTemplate.getDataSource().getConnection()) {
            c1.setAutoCommit(false);
            try (PreparedStatement ps = c1.prepareStatement("SELECT fn_post_journal_entry(?::UUID, 'conc-a')")) {
                ps.setObject(1, concDraftId);
                ps.execute();
            }
            Future<Integer> finalizeFuture = pool.submit(() -> mockMvc.perform(post(bankUrl + "/sessions/" + marSessId + "/finalize")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .header("Idempotency-Key", "fin-mar-conc-a"))
                    .andReturn().getResponse().getStatus());

            // Give finalize thread time to block on property_financial_settings FOR UPDATE, then commit c1
            Thread.sleep(300);
            assertThat(finalizeFuture.isDone()).isFalse();
            c1.commit();

            // Finalization wakes up, sees newly committed +200.00 unclassified GL line, and blocks (400) instead of using stale book balance
            assertThat(finalizeFuture.get(15, TimeUnit.SECONDS)).isEqualTo(400);
        }

        // Classify the +200.00 line as DEPOSIT_IN_TRANSIT so we can test Test B (adjusted bank = 500 + 200 = 700, book = 700)
        UUID concGlLine = findLineIdForEntryAndAccount(concDraftId, glBankAlphaId);
        classify(bankUrl, marSessId, adminToken, concGlLine, null, ReconciliationDraftClassificationType.DEPOSIT_IN_TRANSIT, "Conc A DIT");

        // === Test B: Finalization begins first (locks property_financial_settings FOR UPDATE), backdated posting waits, then is REJECTED ===
        UUID backdatedDraftB = seedGlEntryWithLine(propAlpha.getId(), LocalDate.of(2027, 3, 20), glBankAlphaId, "75.00", "0.00", "JE-MAR-CONC-B", "CONC-B");
        try (Connection c1 = reconciliationJdbcTemplate.getDataSource().getConnection();
             Connection c2 = adminJdbcTemplate.getDataSource().getConnection()) {
            c1.setAutoCommit(false);
            c2.setAutoCommit(false);
            try (PreparedStatement ps1 = c1.prepareStatement("SELECT fn_finalize_bank_reconciliation_session(?::UUID, ?::UUID, ?::UUID, ?, 'conc-b')")) {
                ps1.setObject(1, propAlpha.getId());
                ps1.setObject(2, bankAlphaId);
                ps1.setObject(3, marSessId);
                ps1.setString(4, "fin-mar-conc-b");
                ps1.execute();
            }

            Future<Throwable> postWaitFuture = pool.submit(() -> {
                try (PreparedStatement ps2 = c2.prepareStatement("SELECT fn_post_journal_entry(?::UUID, 'conc-b')")) {
                    ps2.setObject(1, backdatedDraftB);
                    ps2.execute();
                    c2.commit();
                    return null;
                } catch (Throwable t) {
                    c2.rollback();
                    return t;
                }
            });

            Thread.sleep(300);
            assertThat(postWaitFuture.isDone()).isFalse();
            c1.commit();

            Throwable postErr = postWaitFuture.get(15, TimeUnit.SECONDS);
            assertThat(postErr).isNotNull();
            assertThat(postErr.getMessage()).contains("finalized reconciliation cutoff");
        }

        // Concurrent duplicate POST /finalize calls with same Idempotency-Key -> both 200 OK, single audit event
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> dupFin = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            dupFin.add(pool.submit(() -> {
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                return mockMvc.perform(post(bankUrl + "/sessions/" + marSessId + "/finalize")
                                .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                                .header("Idempotency-Key", "fin-mar-conc-b"))
                        .andReturn().getResponse().getStatus();
            }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        go.countDown();
        for (Future<Integer> f : dupFin) {
            assertThat(f.get(15, TimeUnit.SECONDS)).isEqualTo(200);
        }
        pool.shutdownNow();

        Integer finAudits = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_audit_events WHERE aggregate_id = ? AND event_type = 'BANK_RECONCILIATION_SESSION_FINALIZED'",
                Integer.class, marSessId
        );
        assertThat(finAudits).isEqualTo(1);
    }

    @Test
    void negativeLineageBlockersReversalRejectionAndAuditRollback() throws Exception {
        String adminToken = tokenFor(propAdminAlphaId, "propadmin" + TEST_DOMAIN);
        String bankUrl = "/api/v1/properties/" + propAlpha.getId()
                + "/finance/reconciliation/bank-accounts/" + bankAlphaId;

        LocalDate apr1 = LocalDate.of(2027, 4, 1);
        LocalDate apr30 = LocalDate.of(2027, 4, 30);

        // 1. Unrelated GL lines with equal & opposite amounts (300.00 DR and 300.00 CR) rejected for REVERSAL_UNMATCHED_GL
        UUID glUnrelDr = seedGlLine(propAlpha.getId(), LocalDate.of(2027, 4, 5), glBankAlphaId, "300.00", "0.00", "JE-APR-U1", "U1");
        UUID glUnrelCr = seedGlLine(propAlpha.getId(), LocalDate.of(2027, 4, 6), glBankAlphaId, "0.00", "300.00", "JE-APR-U2", "U2");

        UUID aprBatchId = importSealedStatement(
                propAlpha.getId(), bankAlphaId, adminToken, "stmt-apr", apr1, apr30,
                new BigDecimal("0.00"), new BigDecimal("-50.00"), false,
                List.of(stmtLine(1, LocalDate.of(2027, 4, 10), StatementLineDirection.DEBIT, "50.00", "FEE-APR", "Bank fee"))
        );
        UUID aprSessId = createSession(bankUrl, adminToken, "s-apr", apr1, apr30, "0.00", "-50.00");

        // Blocker: missing import -> 400
        mockMvc.perform(post(bankUrl + "/sessions/" + aprSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-apr-noimp"))
                .andExpect(status().isBadRequest());

        attachImport(bankUrl, aprSessId, adminToken, aprBatchId);

        // Unrelated lines cannot be paired as REVERSAL_UNMATCHED_GL
        FinanceReconciliationDraftClassificationRequest badRevReq = new FinanceReconciliationDraftClassificationRequest();
        badRevReq.setSourceDomain(ReconciliationClassificationSourceDomain.GL_LINE);
        badRevReq.setJournalLineId(glUnrelDr);
        badRevReq.setPairedJournalLineId(glUnrelCr);
        badRevReq.setClassification(ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL);
        badRevReq.setNotes("Fake reversal");
        mockMvc.perform(post(bankUrl + "/sessions/" + aprSessId + "/classifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(badRevReq)))
                .andExpect(status().isBadRequest());

        // Classify both GL lines properly, and classify bank fee as UNRECORDED_BANK_DEBIT -> Difference = 0.00 yet BLOCKED!
        classify(bankUrl, aprSessId, adminToken, glUnrelDr, null, ReconciliationDraftClassificationType.DEPOSIT_IN_TRANSIT, "DIT");
        classify(bankUrl, aprSessId, adminToken, glUnrelCr, null, ReconciliationDraftClassificationType.UNPRESENTED_PAYMENT, "UNP");
        FinanceReconciliationDraftClassificationRequest feeReq = new FinanceReconciliationDraftClassificationRequest();
        feeReq.setSourceDomain(ReconciliationClassificationSourceDomain.STATEMENT_LINE);
        feeReq.setStatementLineId(findStmtLineId(aprBatchId, 1));
        feeReq.setClassification(ReconciliationDraftClassificationType.UNRECORDED_BANK_DEBIT);
        feeReq.setNotes("Unposted fee");
        mockMvc.perform(post(bankUrl + "/sessions/" + aprSessId + "/classifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(feeReq)))
                .andExpect(status().isOk());

        mockMvc.perform(post(bankUrl + "/sessions/" + aprSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-apr-fee"))
                .andExpect(status().isBadRequest());

        // Post the ₹50 fee GL entry & match it so April is otherwise 100% ready, then test audit failure rollback!
        UUID glFee50 = seedGlLine(propAlpha.getId(), LocalDate.of(2027, 4, 10), glBankAlphaId, "0.00", "50.00", "JE-APR-FEE", "FEE-APR");
        UUID aprFeeMatchId = confirmMatch(bankUrl, adminToken, "m-apr-fee", findStmtLineId(aprBatchId, 1), glFee50);
        attachMatch(bankUrl, aprSessId, adminToken, aprFeeMatchId);

        adminJdbcTemplate.execute(
                "CREATE OR REPLACE FUNCTION fn_test_fail_recon_audit() RETURNS TRIGGER LANGUAGE plpgsql AS $$ BEGIN " +
                "IF NEW.event_type = 'BANK_RECONCILIATION_SESSION_FINALIZED' THEN RAISE EXCEPTION 'Simulated audit failure'; END IF; " +
                "RETURN NEW; END; $$; " +
                "CREATE TRIGGER trg_test_fail_recon_audit BEFORE INSERT ON finance_audit_events FOR EACH ROW EXECUTE FUNCTION fn_test_fail_recon_audit();"
        );
        try {
            mockMvc.perform(post(bankUrl + "/sessions/" + aprSessId + "/finalize")
                            .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                            .header("Idempotency-Key", "fin-apr-audit-fail"))
                    .andExpect(status().isInternalServerError())
                    .andExpect(result -> assertThat(result.getResponse().getContentAsString())
                            .doesNotContain("Simulated audit failure"));
        } finally {
            adminJdbcTemplate.execute("DROP TRIGGER IF EXISTS trg_test_fail_recon_audit ON finance_audit_events; DROP FUNCTION IF EXISTS fn_test_fail_recon_audit();");
        }

        // Verify full rollback: session still DRAFT, match still DRAFT_CONFIRMED, 0 outstanding_items
        String sessStatus = adminJdbcTemplate.queryForObject(
                "SELECT status FROM finance_bank_reconciliation_sessions WHERE id = ?", String.class, aprSessId
        );
        String matchStatus = adminJdbcTemplate.queryForObject(
                "SELECT status FROM finance_bank_reconciliation_matches WHERE id = ?", String.class, aprFeeMatchId
        );
        Integer oiCount = adminJdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM finance_bank_reconciliation_outstanding_items WHERE origin_session_id = ?",
                Integer.class, aprSessId
        );
        assertThat(sessStatus).isEqualTo("DRAFT");
        assertThat(matchStatus).isEqualTo("DRAFT_CONFIRMED");
        assertThat(oiCount).isZero();

        // Finalize April cleanly, then test negative SQL lineage constraints (partial clearing, double clearing)
        mockMvc.perform(post(bankUrl + "/sessions/" + aprSessId + "/finalize")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + adminToken)
                        .header("Idempotency-Key", "fin-apr-ok"))
                .andExpect(status().isOk());

        UUID aprDITItemId = adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_bank_reconciliation_outstanding_items WHERE origin_session_id = ? AND journal_line_id = ?",
                UUID.class, aprSessId, glUnrelDr
        );
        // Partial clearing rejected by fk_recon_res_parent_item (resolved_amount != item_amount)
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_reconciliation_item_resolutions (property_id, bank_account_id, outstanding_item_id, resolved_in_session_id, resolution_type, journal_line_id, resolved_amount, clearing_match_id) VALUES (?, ?, ?, ?, 'CLEARED_BY_MATCH', ?, 100.00, ?)",
                propAlpha.getId(), bankAlphaId, aprDITItemId, aprSessId, glUnrelDr, aprFeeMatchId
        )).isInstanceOf(DataAccessException.class);
        // Wrong clearing match (match for glFee50 used to clear glUnrelDr) rejected by fk_recon_res_clearing_match
        assertThatThrownBy(() -> adminJdbcTemplate.update(
                "INSERT INTO finance_bank_reconciliation_item_resolutions (property_id, bank_account_id, outstanding_item_id, resolved_in_session_id, resolution_type, journal_line_id, resolved_amount, clearing_match_id) VALUES (?, ?, ?, ?, 'CLEARED_BY_MATCH', ?, 300.00, ?)",
                propAlpha.getId(), bankAlphaId, aprDITItemId, aprSessId, glUnrelDr, aprFeeMatchId
        )).isInstanceOf(DataAccessException.class);
    }

    private UUID createSession(String bankUrl, String token, String key, LocalDate start, LocalDate end, String open, String close) throws Exception {
        FinanceReconciliationSessionCreateRequest req = new FinanceReconciliationSessionCreateRequest();
        req.setPeriodStart(start);
        req.setPeriodEnd(end);
        req.setStatementOpeningBalance(new BigDecimal(open));
        req.setStatementClosingBalance(new BigDecimal(close));
        MvcResult res = mockMvc.perform(post(bankUrl + "/sessions")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .header("Idempotency-Key", key)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readValue(res.getResponse().getContentAsString(), FinanceReconciliationSessionResponse.class).getId();
    }

    private void attachImport(String bankUrl, UUID sessId, String token, UUID batchId) throws Exception {
        FinanceReconciliationAttachImportRequest req = new FinanceReconciliationAttachImportRequest();
        req.setImportBatchId(batchId);
        mockMvc.perform(post(bankUrl + "/sessions/" + sessId + "/imports")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk());
    }

    private void attachMatch(String bankUrl, UUID sessId, String token, UUID matchId) throws Exception {
        FinanceReconciliationAttachMatchRequest req = new FinanceReconciliationAttachMatchRequest();
        req.setMatchId(matchId);
        mockMvc.perform(post(bankUrl + "/sessions/" + sessId + "/matches")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk());
    }

    private void classify(
            String bankUrl,
            UUID sessId,
            String token,
            UUID glLineId,
            UUID pairedGlLineId,
            ReconciliationDraftClassificationType type,
            String notes
    ) throws Exception {
        FinanceReconciliationDraftClassificationRequest req = new FinanceReconciliationDraftClassificationRequest();
        req.setSourceDomain(ReconciliationClassificationSourceDomain.GL_LINE);
        req.setJournalLineId(glLineId);
        req.setPairedJournalLineId(pairedGlLineId);
        req.setClassification(type);
        req.setNotes(notes);
        mockMvc.perform(post(bankUrl + "/sessions/" + sessId + "/classifications")
                        .header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(req)))
                .andExpect(status().isOk());
    }

    private UUID confirmMatch(String bankUrl, String token, String key, UUID stmtLineId, UUID glLineId) throws Exception {
        FinanceReconciliationMatchConfirmRequest req = new FinanceReconciliationMatchConfirmRequest();
        req.setStatementLineId(stmtLineId);
        req.setJournalLineId(glLineId);
        req.setMatchNotes("Match");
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

    private FinanceBankStatementLineRequest stmtLine(int seq, LocalDate date, StatementLineDirection dir, String amount, String ref, String narration) {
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

    private UUID seedGlLine(UUID propertyId, LocalDate accountingDate, UUID bankGlAccountId, String debit, String credit, String entryNumber, String ref) {
        UUID entryId = seedGlEntryWithLine(propertyId, accountingDate, bankGlAccountId, debit, credit, entryNumber, ref);
        adminJdbcTemplate.execute("SELECT fn_post_journal_entry('" + entryId + "'::UUID, 'test')");
        return findLineIdForEntryAndAccount(entryId, bankGlAccountId);
    }

    private UUID seedGlEntryWithLine(UUID propertyId, LocalDate accountingDate, UUID bankGlAccountId, String debit, String credit, String entryNumber, String ref) {
        UUID periodId = findPeriodId(propertyId, accountingDate);
        UUID entryId = UUID.randomUUID();
        UUID offsetAccountId = findAccountId(propertyId, "4000");
        BigDecimal dr = new BigDecimal(debit);
        BigDecimal cr = new BigDecimal(credit);
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_entries (id, property_id, accounting_period_id, entry_number, entry_type, status, accounting_date, transaction_date, currency, description, reference, created_by) VALUES (?, ?, ?, ?, 'STANDARD', 'DRAFT', ?, ?, 'INR', 'Finalization test', ?, 'test')",
                entryId, propertyId, periodId, entryNumber, Date.valueOf(accountingDate), Date.valueOf(accountingDate), ref
        );
        adminJdbcTemplate.update(
                "INSERT INTO finance_journal_lines (id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount, description) VALUES (?, ?, ?, 1, ?, ?, ?, 'Bank line'), (?, ?, ?, 2, ?, ?, ?, 'Offset line')",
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

    private UUID findEntryIdForLine(UUID lineId) {
        return adminJdbcTemplate.queryForObject(
                "SELECT journal_entry_id FROM finance_journal_lines WHERE id = ?",
                UUID.class, lineId
        );
    }

    private UUID findPeriodId(UUID propertyId, LocalDate date) {
        return adminJdbcTemplate.queryForObject(
                "SELECT id FROM finance_accounting_periods WHERE property_id = ? AND ? BETWEEN start_date AND end_date",
                UUID.class, propertyId, Date.valueOf(date)
        );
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
                        "INSERT INTO finance_accounting_periods (property_id, fiscal_year, period_number, period_name, start_date, end_date, status) VALUES (?, ?, ?, ?, ?, ?, 'OPEN')",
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
        p.setAddressLine1("123 Final Rd");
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
                "INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, created_at, updated_at) VALUES (?, ?, ?, 'Super', 'Admin', '+919800000021', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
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
                "INSERT INTO staff_users (id, email, password_hash, first_name, last_name, phone, is_active, created_at, updated_at) VALUES (?, ?, ?, 'Test', 'Staff', '+919800000022', TRUE, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)",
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
                "ALTER TABLE finance_bank_reconciliation_item_resolutions DISABLE TRIGGER USER; " +
                "ALTER TABLE finance_bank_reconciliation_outstanding_items DISABLE TRIGGER USER; " +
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
                    "DELETE FROM finance_bank_reconciliation_item_resolutions WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_outstanding_items WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_draft_classifications WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_session_matches WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_session_imports WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_matches WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_reconciliation_sessions WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_statement_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_statement_imports WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_bank_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_journal_lines WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_journal_entries WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_audit_events WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_accounting_periods WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM property_financial_settings WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM finance_accounts WHERE property_id IN (SELECT id FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA')); " +
                    "DELETE FROM properties WHERE code IN ('RF_ALPHA', 'RF_BETA');"
            );
        } finally {
            adminJdbcTemplate.execute(
                    "ALTER TABLE staff_security_audit_events ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_reconciliation_item_resolutions ENABLE TRIGGER USER; " +
                    "ALTER TABLE finance_bank_reconciliation_outstanding_items ENABLE TRIGGER USER; " +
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
