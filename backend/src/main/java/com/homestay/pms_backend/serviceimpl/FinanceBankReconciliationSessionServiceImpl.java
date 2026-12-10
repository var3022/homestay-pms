package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachImportRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachMatchRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationDraftClassificationRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCancelRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionPreviewResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse.AttachedImportSummary;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse.AttachedMatchSummary;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse.DraftClassificationSummary;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSnapshotResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSnapshotResponse.DuplicateDispositionSnapshot;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSnapshotResponse.ItemResolutionSnapshot;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSnapshotResponse.OutstandingItemSnapshot;
import com.homestay.pms_backend.entity.FinanceBankAccount;
import com.homestay.pms_backend.entity.FinanceBankReconciliationSession;
import com.homestay.pms_backend.enums.ReconciliationClassificationSourceDomain;
import com.homestay.pms_backend.enums.ReconciliationDraftClassificationType;
import com.homestay.pms_backend.enums.ReconciliationSessionStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.DuplicateResourceException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.FinanceBankAccountRepository;
import com.homestay.pms_backend.repository.FinanceBankReconciliationSessionRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.service.FinanceBankReconciliationSessionService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class FinanceBankReconciliationSessionServiceImpl implements FinanceBankReconciliationSessionService {

    private static final int DEFAULT_PAGE = 0;
    private static final int DEFAULT_SIZE = 25;
    private static final int MAX_SIZE = 100;
    private static final BigDecimal MAX_MONETARY = new BigDecimal("9999999999999999.99");

    private final FinanceBankReconciliationSessionRepository sessionRepository;
    private final FinanceBankAccountRepository bankAccountRepository;
    private final PropertyRepository propertyRepository;
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private NamedParameterJdbcTemplate reconciliationJdbcTemplate;
    private final TransactionTemplate writeTemplate;
    private final TransactionTemplate readNewTemplate;

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired
    public FinanceBankReconciliationSessionServiceImpl(
            FinanceBankReconciliationSessionRepository sessionRepository,
            FinanceBankAccountRepository bankAccountRepository,
            PropertyRepository propertyRepository,
            NamedParameterJdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager
    ) {
        this.sessionRepository = Objects.requireNonNull(sessionRepository);
        this.bankAccountRepository = Objects.requireNonNull(bankAccountRepository);
        this.propertyRepository = Objects.requireNonNull(propertyRepository);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        Objects.requireNonNull(transactionManager);
        this.writeTemplate = new TransactionTemplate(transactionManager);
        this.readNewTemplate = new TransactionTemplate(transactionManager);
        this.readNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readNewTemplate.setReadOnly(true);
    }

    /**
     * Optional by design: an unprovisioned finalization role must disable the operation,
     * not silently fall back to the broadly privileged pms_app connection.
     */
    @Autowired(required = false)
    public void setReconciliationJdbcTemplate(
            @Qualifier("reconciliationJdbcTemplate") NamedParameterJdbcTemplate reconciliationJdbcTemplate) {
        this.reconciliationJdbcTemplate = Objects.requireNonNull(reconciliationJdbcTemplate);
    }

    @Override
    public FinanceReconciliationSessionResponse createSession(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKeyRaw,
            FinanceReconciliationSessionCreateRequest request
    ) {
        String idempotencyKey = normalizeIdempotencyKey(idempotencyKeyRaw);
        if (request == null || request.getPeriodStart() == null || request.getPeriodEnd() == null
                || request.getStatementOpeningBalance() == null || request.getStatementClosingBalance() == null) {
            throw new BusinessValidationException(
                    "periodStart, periodEnd, statementOpeningBalance, and statementClosingBalance are required."
            );
        }
        if (request.getPeriodStart().isAfter(request.getPeriodEnd())) {
            throw new BusinessValidationException("periodStart must not be after periodEnd.");
        }
        BigDecimal opening = requireExactScale2(request.getStatementOpeningBalance(), "statementOpeningBalance");
        BigDecimal closing = requireExactScale2(request.getStatementClosingBalance(), "statementClosingBalance");
        String notes = normalizeOptional(request.getNotes());
        if (notes != null && notes.length() > 500) {
            throw new BusinessValidationException("notes must not exceed 500 characters.");
        }

        String fingerprint = sha256Hex(
                propertyId + "|" + bankAccountId + "|" + request.getPeriodStart() + "|" + request.getPeriodEnd()
                        + "|" + opening.toPlainString() + "|" + closing.toPlainString()
                        + "|" + (notes == null ? "" : notes)
        );

        try {
            return writeTemplate.execute(tx -> executeCreateSession(
                    propertyId, bankAccountId, idempotencyKey, fingerprint, request, opening, closing, notes
            ));
        } catch (DataIntegrityViolationException ex) {
            Optional<FinanceReconciliationSessionResponse> replayed = readNewTemplate.execute(tx -> {
                Optional<FinanceBankReconciliationSession> existing = sessionRepository
                        .findByPropertyIdAndBankAccountIdAndIdempotencyKey(propertyId, bankAccountId, idempotencyKey);
                if (existing.isPresent()) {
                    FinanceBankReconciliationSession session = existing.get();
                    if (!session.getRequestFingerprint().equals(fingerprint)) {
                        throw new DuplicateResourceException(
                                "Idempotency-Key was already used with a different session payload."
                        );
                    }
                    if (session.getStatus() == ReconciliationSessionStatus.CANCELLED) {
                        throw new DuplicateResourceException(
                                "Idempotency-Key belongs to a cancelled session; supply a new Idempotency-Key."
                        );
                    }
                    return Optional.of(loadFullSessionResponse(session, true));
                }
                return Optional.empty();
            });
            if (replayed != null && replayed.isPresent()) {
                return replayed.get();
            }
            throw new DuplicateResourceException(
                    "An active draft session or overlapping period already exists for this bank account."
            );
        }
    }

    private FinanceReconciliationSessionResponse executeCreateSession(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey,
            String fingerprint,
            FinanceReconciliationSessionCreateRequest request,
            BigDecimal opening,
            BigDecimal closing,
            String notes
    ) {
        FinanceBankAccount bankAccount = requireBankAccountInProperty(propertyId, bankAccountId);
        if (!bankAccount.isActive()) {
            throw new BusinessValidationException(
                    "Cannot create reconciliation session for inactive bank account " + bankAccountId + "."
            );
        }

        lockBankAccount(propertyId, bankAccountId);

        Optional<FinanceBankReconciliationSession> existingByKey = sessionRepository
                .findByPropertyIdAndBankAccountIdAndIdempotencyKey(propertyId, bankAccountId, idempotencyKey);
        if (existingByKey.isPresent()) {
            FinanceBankReconciliationSession existing = existingByKey.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new DuplicateResourceException(
                        "Idempotency-Key was already used with a different session payload."
                );
            }
            if (existing.getStatus() == ReconciliationSessionStatus.CANCELLED) {
                throw new DuplicateResourceException(
                        "Idempotency-Key belongs to a cancelled session; supply a new Idempotency-Key."
                );
            }
            return loadFullSessionResponse(existing, true);
        }

        Integer activeDrafts = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_sessions
                WHERE bank_account_id = :bankAccountId
                  AND status = 'DRAFT'
                """,
                new MapSqlParameterSource("bankAccountId", bankAccountId),
                Integer.class
        );
        if (activeDrafts != null && activeDrafts > 0) {
            throw new DuplicateResourceException(
                    "An active DRAFT reconciliation session already exists for bank account " + bankAccountId + "."
            );
        }

        Integer overlaps = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_sessions
                WHERE bank_account_id = :bankAccountId
                  AND status <> 'CANCELLED'
                  AND daterange(period_start, period_end, '[]') && daterange(:periodStart, :periodEnd, '[]')
                """,
                new MapSqlParameterSource()
                        .addValue("bankAccountId", bankAccountId)
                        .addValue("periodStart", Date.valueOf(request.getPeriodStart()))
                        .addValue("periodEnd", Date.valueOf(request.getPeriodEnd())),
                Integer.class
        );
        if (overlaps != null && overlaps > 0) {
            throw new DuplicateResourceException(
                    "Requested reconciliation period overlaps an existing active session."
            );
        }

        String actor = resolveActor();
        FinanceBankReconciliationSession session = new FinanceBankReconciliationSession();
        session.setId(UUID.randomUUID());
        session.setPropertyId(propertyId);
        session.setBankAccountId(bankAccountId);
        session.setGlAccountId(bankAccount.getGlAccountId());
        session.setCurrency(bankAccount.getCurrency());
        session.setPeriodStart(request.getPeriodStart());
        session.setPeriodEnd(request.getPeriodEnd());
        session.setStatementOpeningBalance(opening);
        session.setStatementClosingBalance(closing);
        session.setStatus(ReconciliationSessionStatus.DRAFT);
        session.setIdempotencyKey(idempotencyKey);
        session.setRequestFingerprint(fingerprint);
        session.setNotes(notes);
        session.setCreatedBy(actor);
        session.setCreatedAt(Instant.now());

        FinanceBankReconciliationSession saved = sessionRepository.saveAndFlush(session);
        appendAuditEvent(
                propertyId,
                "BANK_RECONCILIATION_SESSION_CREATED",
                saved.getId(),
                actor,
                String.format(
                        Locale.ROOT,
                        "{\"sessionId\":\"%s\",\"bankAccountId\":\"%s\",\"periodStart\":\"%s\",\"periodEnd\":\"%s\",\"opening\":\"%s\",\"closing\":\"%s\",\"currency\":\"%s\"}",
                        saved.getId(),
                        bankAccountId,
                        saved.getPeriodStart(),
                        saved.getPeriodEnd(),
                        saved.getStatementOpeningBalance().toPlainString(),
                        saved.getStatementClosingBalance().toPlainString(),
                        saved.getCurrency()
                )
        );
        return loadFullSessionResponse(saved, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<FinanceReconciliationSessionResponse> listSessions(
            UUID propertyId,
            UUID bankAccountId,
            ReconciliationSessionStatus status,
            Integer pageRaw,
            Integer sizeRaw
    ) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        Pageable pageable = buildPageable(pageRaw, sizeRaw);
        Page<FinanceBankReconciliationSession> pageResult = status == null
                ? sessionRepository.findByPropertyIdAndBankAccountIdOrderByPeriodEndDescIdAsc(propertyId, bankAccountId, pageable)
                : sessionRepository.findByPropertyIdAndBankAccountIdAndStatusOrderByPeriodEndDescIdAsc(
                        propertyId, bankAccountId, status, pageable
                );
        return pageResult.map(s -> loadFullSessionResponse(s, false));
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceReconciliationSessionResponse getSession(UUID propertyId, UUID bankAccountId, UUID sessionId) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        FinanceBankReconciliationSession session = requireSession(propertyId, bankAccountId, sessionId);
        return loadFullSessionResponse(session, false);
    }

    @Override
    @Transactional
    public FinanceReconciliationSessionResponse attachImport(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            FinanceReconciliationAttachImportRequest request
    ) {
        if (request == null || request.getImportBatchId() == null) {
            throw new BusinessValidationException("importBatchId is required.");
        }
        requireBankAccountInProperty(propertyId, bankAccountId);
        lockBankAccount(propertyId, bankAccountId);
        FinanceBankReconciliationSession session = requireSession(propertyId, bankAccountId, sessionId);
        if (session.getStatus() != ReconciliationSessionStatus.DRAFT) {
            throw new DuplicateResourceException("Cannot attach statement imports to a non-DRAFT session.");
        }

        // Idempotent if already actively claimed by this exact session
        Integer alreadyInSession = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_session_imports
                WHERE session_id = :sessionId
                  AND import_batch_id = :batchId
                  AND claim_active = TRUE
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("batchId", request.getImportBatchId()),
                Integer.class
        );
        if (alreadyInSession != null && alreadyInSession > 0) {
            return loadFullSessionResponse(session, true);
        }

        List<ImportRow> imports = jdbcTemplate.query(
                """
                SELECT id, status, currency, statement_from, statement_to
                FROM finance_bank_statement_imports
                WHERE id = :batchId
                  AND property_id = :propertyId
                  AND bank_account_id = :bankAccountId
                """,
                new MapSqlParameterSource()
                        .addValue("batchId", request.getImportBatchId())
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId),
                (rs, rowNum) -> new ImportRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("status"),
                        rs.getString("currency"),
                        rs.getDate("statement_from").toLocalDate(),
                        rs.getDate("statement_to").toLocalDate()
                )
        );
        if (imports.isEmpty()) {
            throw new ResourceNotFoundException("Statement import not found with id: " + request.getImportBatchId());
        }
        ImportRow imp = imports.get(0);
        if (!"SEALED".equals(imp.status())) {
            throw new BusinessValidationException("Only SEALED statement imports can be attached to a session.");
        }
        if (!imp.currency().equals(session.getCurrency())) {
            throw new BusinessValidationException("Statement import currency does not match session currency.");
        }
        if (imp.from().isBefore(session.getPeriodStart()) || imp.to().isAfter(session.getPeriodEnd())) {
            throw new BusinessValidationException(
                    "Statement import period falls outside session period (" + session.getPeriodStart() + " to " + session.getPeriodEnd() + ")."
            );
        }

        Integer claimedElsewhere = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_session_imports
                WHERE import_batch_id = :batchId
                  AND claim_active = TRUE
                  AND session_id <> :sessionId
                """,
                new MapSqlParameterSource()
                        .addValue("batchId", request.getImportBatchId())
                        .addValue("sessionId", sessionId),
                Integer.class
        );
        if (claimedElsewhere != null && claimedElsewhere > 0) {
            throw new DuplicateResourceException("Statement import is already claimed by another active session.");
        }

        Integer overlappingInSession = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_session_imports si_claim
                JOIN finance_bank_statement_imports si2 ON si2.id = si_claim.import_batch_id
                WHERE si_claim.session_id = :sessionId
                  AND si_claim.claim_active = TRUE
                  AND daterange(si2.statement_from, si2.statement_to, '[]') && daterange(:stmtFrom, :stmtTo, '[]')
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("stmtFrom", Date.valueOf(imp.from()))
                        .addValue("stmtTo", Date.valueOf(imp.to())),
                Integer.class
        );
        if (overlappingInSession != null && overlappingInSession > 0) {
            throw new DuplicateResourceException("Statement import date range overlaps an import already attached to this session.");
        }

        String actor = resolveActor();
        UUID claimId = UUID.randomUUID();
        jdbcTemplate.update(
                """
                INSERT INTO finance_bank_reconciliation_session_imports
                    (id, property_id, bank_account_id, session_id, import_batch_id, claim_active, attached_by)
                VALUES
                    (:id, :propertyId, :bankAccountId, :sessionId, :batchId, TRUE, :actor)
                """,
                new MapSqlParameterSource()
                        .addValue("id", claimId)
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId)
                        .addValue("sessionId", sessionId)
                        .addValue("batchId", request.getImportBatchId())
                        .addValue("actor", actor)
        );
        appendAuditEvent(
                propertyId,
                "BANK_RECONCILIATION_SESSION_IMPORT_ATTACHED",
                sessionId,
                actor,
                String.format(Locale.ROOT, "{\"sessionId\":\"%s\",\"importBatchId\":\"%s\"}", sessionId, request.getImportBatchId())
        );
        return loadFullSessionResponse(session, false);
    }

    @Override
    @Transactional
    public FinanceReconciliationSessionResponse attachMatch(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            FinanceReconciliationAttachMatchRequest request
    ) {
        if (request == null || request.getMatchId() == null) {
            throw new BusinessValidationException("matchId is required.");
        }
        requireBankAccountInProperty(propertyId, bankAccountId);
        lockBankAccount(propertyId, bankAccountId);
        FinanceBankReconciliationSession session = requireSession(propertyId, bankAccountId, sessionId);
        if (session.getStatus() != ReconciliationSessionStatus.DRAFT) {
            throw new DuplicateResourceException("Cannot attach matches to a non-DRAFT session.");
        }

        Integer alreadyInSession = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_session_matches
                WHERE session_id = :sessionId
                  AND match_id = :matchId
                  AND claim_active = TRUE
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("matchId", request.getMatchId()),
                Integer.class
        );
        if (alreadyInSession != null && alreadyInSession > 0) {
            return loadFullSessionResponse(session, true);
        }

        List<MatchEligibilityRow> matches = jdbcTemplate.query(
                """
                SELECT m.id,
                       m.status,
                       sl.import_batch_id,
                       je.accounting_date
                FROM finance_bank_reconciliation_matches m
                JOIN finance_bank_statement_lines sl ON sl.id = m.statement_line_id
                JOIN finance_journal_lines jl ON jl.id = m.journal_line_id
                JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
                WHERE m.id = :matchId
                  AND m.property_id = :propertyId
                  AND m.bank_account_id = :bankAccountId
                """,
                new MapSqlParameterSource()
                        .addValue("matchId", request.getMatchId())
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId),
                (rs, rowNum) -> new MatchEligibilityRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("status"),
                        rs.getObject("import_batch_id", UUID.class),
                        rs.getDate("accounting_date").toLocalDate()
                )
        );
        if (matches.isEmpty()) {
            throw new ResourceNotFoundException("Reconciliation match not found with id: " + request.getMatchId());
        }
        MatchEligibilityRow match = matches.get(0);
        if (!"DRAFT_CONFIRMED".equals(match.status())) {
            throw new BusinessValidationException("Only DRAFT_CONFIRMED matches can be attached to a draft session.");
        }
        if (match.accountingDate().isAfter(session.getPeriodEnd())) {
            throw new BusinessValidationException(
                    "Match journal accounting date (" + match.accountingDate() + ") exceeds session periodEnd (" + session.getPeriodEnd() + ")."
            );
        }

        Integer importAttached = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_session_imports
                WHERE session_id = :sessionId
                  AND import_batch_id = :batchId
                  AND claim_active = TRUE
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("batchId", match.importBatchId()),
                Integer.class
        );
        if (importAttached == null || importAttached == 0) {
            throw new BusinessValidationException(
                    "Match's statement import batch is not attached to this draft session."
            );
        }

        Integer claimedElsewhere = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_session_matches
                WHERE match_id = :matchId
                  AND claim_active = TRUE
                  AND session_id <> :sessionId
                """,
                new MapSqlParameterSource()
                        .addValue("matchId", request.getMatchId())
                        .addValue("sessionId", sessionId),
                Integer.class
        );
        if (claimedElsewhere != null && claimedElsewhere > 0) {
            throw new DuplicateResourceException("Match is already claimed by another active session.");
        }

        String actor = resolveActor();
        jdbcTemplate.update(
                """
                INSERT INTO finance_bank_reconciliation_session_matches
                    (id, property_id, bank_account_id, session_id, match_id, claim_active, attached_by)
                VALUES
                    (:id, :propertyId, :bankAccountId, :sessionId, :matchId, TRUE, :actor)
                """,
                new MapSqlParameterSource()
                        .addValue("id", UUID.randomUUID())
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId)
                        .addValue("sessionId", sessionId)
                        .addValue("matchId", request.getMatchId())
                        .addValue("actor", actor)
        );
        appendAuditEvent(
                propertyId,
                "BANK_RECONCILIATION_SESSION_MATCH_ATTACHED",
                sessionId,
                actor,
                String.format(Locale.ROOT, "{\"sessionId\":\"%s\",\"matchId\":\"%s\"}", sessionId, request.getMatchId())
        );
        return loadFullSessionResponse(session, false);
    }

    @Override
    @Transactional
    public FinanceReconciliationSessionResponse upsertDraftClassification(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            FinanceReconciliationDraftClassificationRequest request
    ) {
        if (request == null || request.getSourceDomain() == null || request.getClassification() == null) {
            throw new BusinessValidationException("sourceDomain and classification are required.");
        }
        String notes = normalizeOptional(request.getNotes());
        if (notes == null) {
            throw new BusinessValidationException("A nonblank classification note is required.");
        }
        if (notes.length() > 500) {
            throw new BusinessValidationException("notes must not exceed 500 characters.");
        }

        FinanceBankAccount bankAccount = requireBankAccountInProperty(propertyId, bankAccountId);
        lockBankAccount(propertyId, bankAccountId);
        FinanceBankReconciliationSession session = requireSession(propertyId, bankAccountId, sessionId);
        if (session.getStatus() != ReconciliationSessionStatus.DRAFT) {
            throw new DuplicateResourceException("Draft classifications can only be modified on a DRAFT session.");
        }

        validateClassificationCombo(request);
        String actor = resolveActor();
        UUID targetId;

        if (request.getSourceDomain() == ReconciliationClassificationSourceDomain.STATEMENT_LINE) {
            targetId = request.getStatementLineId();
            List<StmtClassRow> rows = jdbcTemplate.query(
                    """
                    SELECT sl.id, sl.direction, sl.import_batch_id
                    FROM finance_bank_statement_lines sl
                    WHERE sl.id = :stmtLineId
                      AND sl.property_id = :propertyId
                      AND sl.bank_account_id = :bankAccountId
                    """,
                    new MapSqlParameterSource()
                            .addValue("stmtLineId", targetId)
                            .addValue("propertyId", propertyId)
                            .addValue("bankAccountId", bankAccountId),
                    (rs, rowNum) -> new StmtClassRow(
                            rs.getObject("id", UUID.class),
                            rs.getString("direction"),
                            rs.getObject("import_batch_id", UUID.class)
                    )
            );
            if (rows.isEmpty()) {
                throw new ResourceNotFoundException("Statement line not found with id: " + targetId);
            }
            StmtClassRow sl = rows.get(0);
            Integer attached = jdbcTemplate.queryForObject(
                    """
                    SELECT COUNT(*)
                    FROM finance_bank_reconciliation_session_imports
                    WHERE session_id = :sessionId
                      AND import_batch_id = :batchId
                      AND claim_active = TRUE
                    """,
                    new MapSqlParameterSource()
                            .addValue("sessionId", sessionId)
                            .addValue("batchId", sl.importBatchId()),
                    Integer.class
            );
            if (attached == null || attached == 0) {
                throw new BusinessValidationException("Statement line does not belong to an attached import of this session.");
            }
            if (request.getClassification() == ReconciliationDraftClassificationType.UNRECORDED_BANK_CREDIT
                    && !"CREDIT".equals(sl.direction())) {
                throw new BusinessValidationException("UNRECORDED_BANK_CREDIT requires a CREDIT statement line.");
            }
            if (request.getClassification() == ReconciliationDraftClassificationType.UNRECORDED_BANK_DEBIT
                    && !"DEBIT".equals(sl.direction())) {
                throw new BusinessValidationException("UNRECORDED_BANK_DEBIT requires a DEBIT statement line.");
            }

            List<ExistingClassRow> existingRows = jdbcTemplate.query(
                    """
                    SELECT id, classification, notes
                    FROM finance_bank_reconciliation_draft_classifications
                    WHERE session_id = :sessionId AND statement_line_id = :stmtLineId
                    """,
                    new MapSqlParameterSource()
                            .addValue("sessionId", sessionId)
                            .addValue("stmtLineId", targetId),
                    (rs, rowNum) -> new ExistingClassRow(
                            rs.getObject("id", UUID.class),
                            rs.getString("classification"),
                            rs.getString("notes"),
                            null
                    )
            );
            if (existingRows.isEmpty()) {
                jdbcTemplate.update(
                        """
                        INSERT INTO finance_bank_reconciliation_draft_classifications
                            (id, property_id, bank_account_id, gl_account_id, session_id, source_domain, statement_line_id, classification, notes, classified_by)
                        VALUES
                            (:id, :propertyId, :bankAccountId, :glAccountId, :sessionId, 'STATEMENT_LINE', :stmtLineId, :classification, :notes, :actor)
                        """,
                        new MapSqlParameterSource()
                                .addValue("id", UUID.randomUUID())
                                .addValue("propertyId", propertyId)
                                .addValue("bankAccountId", bankAccountId)
                                .addValue("glAccountId", bankAccount.getGlAccountId())
                                .addValue("sessionId", sessionId)
                                .addValue("stmtLineId", targetId)
                                .addValue("classification", request.getClassification().name())
                                .addValue("notes", notes)
                                .addValue("actor", actor)
                );
            } else {
                ExistingClassRow existing = existingRows.get(0);
                if (existing.classification().equals(request.getClassification().name()) && existing.notes().equals(notes)) {
                    return loadFullSessionResponse(session, true);
                }
                jdbcTemplate.update(
                        """
                        UPDATE finance_bank_reconciliation_draft_classifications
                        SET classification = :classification,
                            notes = :notes,
                            updated_by = :actor,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = :id
                        """,
                        new MapSqlParameterSource()
                                .addValue("id", existing.id())
                                .addValue("classification", request.getClassification().name())
                                .addValue("notes", notes)
                                .addValue("actor", actor)
                );
            }
        } else {
            targetId = request.getJournalLineId();
            List<GlClassRow> rows = jdbcTemplate.query(
                    """
                    SELECT jl.id, jl.debit_amount, jl.credit_amount, je.status, je.accounting_date
                    FROM finance_journal_lines jl
                    JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
                    WHERE jl.id = :journalLineId
                      AND jl.property_id = :propertyId
                      AND jl.account_id = :glAccountId
                    """,
                    new MapSqlParameterSource()
                            .addValue("journalLineId", targetId)
                            .addValue("propertyId", propertyId)
                            .addValue("glAccountId", bankAccount.getGlAccountId()),
                    (rs, rowNum) -> new GlClassRow(
                            rs.getObject("id", UUID.class),
                            rs.getBigDecimal("debit_amount"),
                            rs.getBigDecimal("credit_amount"),
                            rs.getString("status"),
                            rs.getDate("accounting_date").toLocalDate()
                    )
            );
            if (rows.isEmpty()) {
                throw new ResourceNotFoundException("Journal line not found for mapped GL account with id: " + targetId);
            }
            GlClassRow gl = rows.get(0);
            if (!"POSTED".equals(gl.status()) && !"REVERSED".equals(gl.status())) {
                throw new BusinessValidationException("Only POSTED or REVERSED journal lines can be classified.");
            }
            if (gl.accountingDate().isAfter(session.getPeriodEnd())) {
                throw new BusinessValidationException("Journal line accounting date exceeds session periodEnd.");
            }
            if (request.getClassification() == ReconciliationDraftClassificationType.DEPOSIT_IN_TRANSIT
                    && gl.debitAmount().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessValidationException("DEPOSIT_IN_TRANSIT requires a positive GL DEBIT line.");
            }
            if (request.getClassification() == ReconciliationDraftClassificationType.UNPRESENTED_PAYMENT
                    && gl.creditAmount().compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessValidationException("UNPRESENTED_PAYMENT requires a positive GL CREDIT line.");
            }
            if (request.getClassification() == ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL) {
                Integer validPair = jdbcTemplate.queryForObject(
                        """
                        SELECT COUNT(*)
                        FROM finance_journal_lines jl1
                        JOIN finance_journal_entries je1 ON je1.id = jl1.journal_entry_id
                        JOIN finance_journal_lines jl2 ON jl2.id = :pairedId
                        JOIN finance_journal_entries je2 ON je2.id = jl2.journal_entry_id
                        WHERE jl1.id = :glLineId
                          AND jl1.property_id = :propertyId
                          AND jl2.property_id = :propertyId
                          AND jl1.account_id = :glAccountId
                          AND jl2.account_id = :glAccountId
                          AND je2.status IN ('POSTED', 'REVERSED')
                          AND je2.accounting_date <= :periodEnd
                          AND jl1.debit_amount = jl2.credit_amount
                          AND jl1.credit_amount = jl2.debit_amount
                          AND (
                              (je1.reversed_by_entry_id = je2.id AND je2.reversal_of_entry_id = je1.id)
                              OR (je2.reversed_by_entry_id = je1.id AND je1.reversal_of_entry_id = je2.id)
                          )
                        """,
                        new MapSqlParameterSource()
                                .addValue("glLineId", targetId)
                                .addValue("pairedId", request.getPairedJournalLineId())
                                .addValue("propertyId", propertyId)
                                .addValue("glAccountId", bankAccount.getGlAccountId())
                                .addValue("periodEnd", Date.valueOf(session.getPeriodEnd())),
                        Integer.class
                );
                if (validPair == null || validPair == 0) {
                    throw new BusinessValidationException(
                            "REVERSAL_UNMATCHED_GL requires a valid V7-linked reversal pair with exact offsetting amounts on the same bank GL account."
                    );
                }
            }

            List<ExistingClassRow> existingRows = jdbcTemplate.query(
                    """
                    SELECT id, classification, notes, paired_journal_line_id
                    FROM finance_bank_reconciliation_draft_classifications
                    WHERE session_id = :sessionId AND journal_line_id = :journalLineId
                    """,
                    new MapSqlParameterSource()
                            .addValue("sessionId", sessionId)
                            .addValue("journalLineId", targetId),
                    (rs, rowNum) -> new ExistingClassRow(
                            rs.getObject("id", UUID.class),
                            rs.getString("classification"),
                            rs.getString("notes"),
                            rs.getObject("paired_journal_line_id", UUID.class)
                    )
            );
            UUID pairedLineId = request.getClassification() == ReconciliationDraftClassificationType.REVERSAL_UNMATCHED_GL
                    ? request.getPairedJournalLineId()
                    : null;
            if (existingRows.isEmpty()) {
                jdbcTemplate.update(
                        """
                        INSERT INTO finance_bank_reconciliation_draft_classifications
                            (id, property_id, bank_account_id, gl_account_id, session_id, source_domain, journal_line_id, paired_journal_line_id, classification, notes, classified_by)
                        VALUES
                            (:id, :propertyId, :bankAccountId, :glAccountId, :sessionId, 'GL_LINE', :journalLineId, :pairedJournalLineId, :classification, :notes, :actor)
                        """,
                        new MapSqlParameterSource()
                                .addValue("id", UUID.randomUUID())
                                .addValue("propertyId", propertyId)
                                .addValue("bankAccountId", bankAccountId)
                                .addValue("glAccountId", bankAccount.getGlAccountId())
                                .addValue("sessionId", sessionId)
                                .addValue("journalLineId", targetId)
                                .addValue("pairedJournalLineId", pairedLineId)
                                .addValue("classification", request.getClassification().name())
                                .addValue("notes", notes)
                                .addValue("actor", actor)
                );
            } else {
                ExistingClassRow existing = existingRows.get(0);
                if (existing.classification().equals(request.getClassification().name())
                        && existing.notes().equals(notes)
                        && Objects.equals(existing.pairedJournalLineId(), pairedLineId)) {
                    return loadFullSessionResponse(session, true);
                }
                jdbcTemplate.update(
                        """
                        UPDATE finance_bank_reconciliation_draft_classifications
                        SET classification = :classification,
                            paired_journal_line_id = :pairedJournalLineId,
                            notes = :notes,
                            updated_by = :actor,
                            updated_at = CURRENT_TIMESTAMP
                        WHERE id = :id
                        """,
                        new MapSqlParameterSource()
                                .addValue("id", existing.id())
                                .addValue("classification", request.getClassification().name())
                                .addValue("pairedJournalLineId", pairedLineId)
                                .addValue("notes", notes)
                                .addValue("actor", actor)
                );
            }
        }

        // Audit event is emitted atomically by DB trigger trg_audit_recon_draft_classification on INSERT/UPDATE.
        return loadFullSessionResponse(session, false);
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceReconciliationSessionPreviewResponse previewSession(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId
    ) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        FinanceBankReconciliationSession session = requireSession(propertyId, bankAccountId, sessionId);
        List<String> blockers = new ArrayList<>();

        if (session.getStatus() != ReconciliationSessionStatus.DRAFT) {
            blockers.add("Session is not in DRAFT status (" + session.getStatus() + ").");
        }

        List<AttachedImportSummary> attachedImports = loadAttachedImports(sessionId);
        if (attachedImports.isEmpty()) {
            blockers.add("No SEALED statement imports are attached to this session.");
        } else {
            validateStatementChain(session, attachedImports, blockers);
        }

        List<AttachedMatchSummary> attachedMatches = loadAttachedMatches(sessionId);

        BigDecimal actualGlBookBalance = jdbcTemplate.queryForObject(
                """
                SELECT COALESCE(SUM(jl.debit_amount - jl.credit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
                WHERE jl.property_id = :propertyId
                  AND jl.account_id = :glAccountId
                  AND je.status IN ('POSTED', 'REVERSED')
                  AND je.accounting_date <= :periodEnd
                """,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("glAccountId", session.getGlAccountId())
                        .addValue("periodEnd", Date.valueOf(session.getPeriodEnd())),
                BigDecimal.class
        );
        if (actualGlBookBalance == null) {
            actualGlBookBalance = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        } else {
            actualGlBookBalance = actualGlBookBalance.setScale(2, RoundingMode.HALF_UP);
        }

        // Open statement lines in attached imports not actively matched in V28
        List<OpenStmtPreviewRow> openStmts = jdbcTemplate.query(
                """
                SELECT sl.id,
                       sl.direction,
                       sl.amount,
                       dc.classification,
                       (
                           SELECT COUNT(*)
                           FROM finance_bank_statement_lines sl2
                           JOIN finance_bank_statement_imports si2 ON si2.id = sl2.import_batch_id
                           WHERE sl2.property_id = :propertyId
                             AND sl2.bank_account_id = :bankAccountId
                             AND si2.status = 'SEALED'
                             AND sl2.row_fingerprint = sl.row_fingerprint
                       ) AS fp_count
                FROM finance_bank_reconciliation_session_imports si_claim
                JOIN finance_bank_statement_lines sl ON sl.import_batch_id = si_claim.import_batch_id
                LEFT JOIN finance_bank_reconciliation_draft_classifications dc
                       ON dc.session_id = si_claim.session_id AND dc.statement_line_id = sl.id
                WHERE si_claim.session_id = :sessionId
                  AND si_claim.claim_active = TRUE
                  AND NOT EXISTS (
                      SELECT 1
                      FROM finance_bank_reconciliation_session_matches sm
                      JOIN finance_bank_reconciliation_matches m ON m.id = sm.match_id
                      WHERE sm.session_id = :sessionId
                        AND sm.claim_active = TRUE
                        AND m.statement_line_id = sl.id
                        AND m.status IN ('DRAFT_CONFIRMED', 'FINALIZED')
                  )
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId),
                (rs, rowNum) -> new OpenStmtPreviewRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("direction"),
                        rs.getBigDecimal("amount"),
                        rs.getString("classification"),
                        rs.getInt("fp_count")
                )
        );

        // Matched statement lines duplicate check (must also be resolved if duplicate warning exists)
        Integer unresolvedDupOnMatched = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_session_imports si_claim
                JOIN finance_bank_statement_lines sl ON sl.import_batch_id = si_claim.import_batch_id
                LEFT JOIN finance_bank_reconciliation_draft_classifications dc
                       ON dc.session_id = si_claim.session_id AND dc.statement_line_id = sl.id
                WHERE si_claim.session_id = :sessionId
                  AND si_claim.claim_active = TRUE
                  AND EXISTS (
                      SELECT 1
                      FROM finance_bank_reconciliation_session_matches sm
                      JOIN finance_bank_reconciliation_matches m ON m.id = sm.match_id
                      WHERE sm.session_id = :sessionId
                        AND sm.claim_active = TRUE
                        AND m.statement_line_id = sl.id
                        AND m.status IN ('DRAFT_CONFIRMED', 'FINALIZED')
                  )
                  AND (
                      SELECT COUNT(*)
                      FROM finance_bank_statement_lines sl2
                      JOIN finance_bank_statement_imports si2 ON si2.id = sl2.import_batch_id
                      WHERE sl2.property_id = :propertyId
                        AND sl2.bank_account_id = :bankAccountId
                        AND si2.status = 'SEALED'
                        AND sl2.row_fingerprint = sl.row_fingerprint
                  ) > 1
                  AND COALESCE(dc.classification, '') <> 'DUPLICATE_CONFIRMED_LEGITIMATE'
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId),
                Integer.class
        );

        BigDecimal unrecordedBankCredits = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal unrecordedBankDebits = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        int duplicateWarnings = unresolvedDupOnMatched == null ? 0 : unresolvedDupOnMatched;
        boolean hasUnclassifiedStmt = false;
        boolean hasUnpostedBankActivity = false;
        boolean hasDisputedBank = false;
        boolean hasDuplicateImportError = false;

        for (OpenStmtPreviewRow s : openStmts) {
            if (s.fingerprintCount() > 1 && !"DUPLICATE_CONFIRMED_LEGITIMATE".equals(s.classification())) {
                duplicateWarnings++;
            }
            if (s.classification() == null) {
                hasUnclassifiedStmt = true;
            } else if ("UNRECORDED_BANK_CREDIT".equals(s.classification())) {
                unrecordedBankCredits = unrecordedBankCredits.add(s.amount());
                hasUnpostedBankActivity = true;
            } else if ("UNRECORDED_BANK_DEBIT".equals(s.classification())) {
                unrecordedBankDebits = unrecordedBankDebits.add(s.amount());
                hasUnpostedBankActivity = true;
            } else if ("BANK_ERROR_DISPUTED".equals(s.classification())) {
                hasDisputedBank = true;
            } else if ("DUPLICATE_CONFIRMED_IMPORT_ERROR".equals(s.classification())) {
                hasDuplicateImportError = true;
            }
        }

        // Open GL lines up to periodEnd not actively matched in V28
        List<OpenGlPreviewRow> openGls = jdbcTemplate.query(
                """
                SELECT jl.id,
                       jl.debit_amount,
                       jl.credit_amount,
                       dc.classification
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
                LEFT JOIN finance_bank_reconciliation_draft_classifications dc
                       ON dc.session_id = :sessionId AND dc.journal_line_id = jl.id
                WHERE jl.property_id = :propertyId
                  AND jl.account_id = :glAccountId
                  AND je.status IN ('POSTED', 'REVERSED')
                  AND je.accounting_date <= :periodEnd
                  AND NOT EXISTS (
                      SELECT 1
                      FROM finance_bank_reconciliation_matches m
                      WHERE m.journal_line_id = jl.id
                        AND m.status = 'FINALIZED'
                  )
                  AND NOT EXISTS (
                      SELECT 1
                      FROM finance_bank_reconciliation_session_matches sm
                      JOIN finance_bank_reconciliation_matches m ON m.id = sm.match_id
                      WHERE sm.session_id = :sessionId
                        AND sm.claim_active = TRUE
                        AND m.journal_line_id = jl.id
                        AND m.status IN ('DRAFT_CONFIRMED', 'FINALIZED')
                  )
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("propertyId", propertyId)
                        .addValue("glAccountId", session.getGlAccountId())
                        .addValue("periodEnd", Date.valueOf(session.getPeriodEnd())),
                (rs, rowNum) -> new OpenGlPreviewRow(
                        rs.getObject("id", UUID.class),
                        rs.getBigDecimal("debit_amount"),
                        rs.getBigDecimal("credit_amount"),
                        rs.getString("classification")
                )
        );

        BigDecimal depositsInTransit = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        BigDecimal unpresentedPayments = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        boolean hasUnclassifiedGl = false;
        boolean hasDisputedGl = false;

        for (OpenGlPreviewRow g : openGls) {
            if (g.classification() == null) {
                hasUnclassifiedGl = true;
            } else if ("DEPOSIT_IN_TRANSIT".equals(g.classification())) {
                depositsInTransit = depositsInTransit.add(g.debitAmount());
            } else if ("UNPRESENTED_PAYMENT".equals(g.classification())) {
                unpresentedPayments = unpresentedPayments.add(g.creditAmount());
            } else if ("GL_ERROR_DISPUTED".equals(g.classification())) {
                hasDisputedGl = true;
            }
        }

        if (hasUnclassifiedStmt) {
            blockers.add("Unclassified bank statement lines remain in attached imports.");
        }
        if (hasUnclassifiedGl) {
            blockers.add("Unclassified GL journal lines remain on or before periodEnd.");
        }
        if (hasUnpostedBankActivity) {
            blockers.add("Unrecorded bank fees/interest/credits must be posted via separate GL journal entries before finalization.");
        }
        if (hasDisputedBank || hasDisputedGl) {
            blockers.add("Unresolved disputed bank or GL items block finalization.");
        }
        if (hasDuplicateImportError || duplicateWarnings > 0) {
            blockers.add("Unresolved duplicate statement evidence warnings block finalization.");
        }

        BigDecimal adjustedBank = session.getStatementClosingBalance()
                .add(depositsInTransit)
                .subtract(unpresentedPayments)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal adjustedBook = actualGlBookBalance
                .add(unrecordedBankCredits)
                .subtract(unrecordedBankDebits)
                .setScale(2, RoundingMode.HALF_UP);
        BigDecimal difference = adjustedBank.subtract(adjustedBook).setScale(2, RoundingMode.HALF_UP);

        if (difference.compareTo(BigDecimal.ZERO) != 0) {
            blockers.add("Reconciled difference is non-zero (" + difference.toPlainString() + ").");
        }

        FinanceReconciliationSessionPreviewResponse resp = new FinanceReconciliationSessionPreviewResponse();
        resp.setSessionId(session.getId());
        resp.setPropertyId(propertyId);
        resp.setBankAccountId(bankAccountId);
        resp.setGlAccountId(session.getGlAccountId());
        resp.setCurrency(session.getCurrency());
        resp.setPeriodStart(session.getPeriodStart());
        resp.setPeriodEnd(session.getPeriodEnd());
        resp.setSessionStatus(session.getStatus());
        resp.setStatementOpeningBalance(session.getStatementOpeningBalance());
        resp.setStatementClosingBalance(session.getStatementClosingBalance());
        resp.setActualGlBookBalance(actualGlBookBalance);
        resp.setDraftDepositsInTransitTotal(depositsInTransit);
        resp.setDraftUnpresentedPaymentsTotal(unpresentedPayments);
        resp.setDraftUnrecordedBankCreditsTotal(unrecordedBankCredits);
        resp.setDraftUnrecordedBankDebitsTotal(unrecordedBankDebits);
        resp.setAdjustedBankBalance(adjustedBank);
        resp.setAdjustedBookBalance(adjustedBook);
        resp.setReconciledDifference(difference);
        resp.setAttachedImportCount(attachedImports.size());
        resp.setActiveMatchedCount(attachedMatches.size());
        resp.setUnmatchedStatementLineCount(openStmts.size());
        resp.setUnmatchedGlLineCount(openGls.size());
        resp.setDuplicateWarningCount(duplicateWarnings);
        resp.setBlockers(blockers);
        resp.setReadyToFinalize(blockers.isEmpty());
        return resp;
    }

    @Override
    @Transactional
    public FinanceReconciliationSessionResponse cancelSession(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            FinanceReconciliationSessionCancelRequest request
    ) {
        if (request == null || request.getReason() == null || request.getReason().trim().isEmpty()) {
            throw new BusinessValidationException("A nonblank cancel reason is required.");
        }
        String reason = request.getReason().trim();
        if (reason.length() > 255) {
            throw new BusinessValidationException("reason must not exceed 255 characters.");
        }

        requireBankAccountInProperty(propertyId, bankAccountId);
        lockBankAccount(propertyId, bankAccountId);
        FinanceBankReconciliationSession session = requireSession(propertyId, bankAccountId, sessionId);
        if (session.getStatus() == ReconciliationSessionStatus.CANCELLED) {
            throw new DuplicateResourceException("Reconciliation session is already cancelled.");
        }

        String actor = resolveActor();
        session.setStatus(ReconciliationSessionStatus.CANCELLED);
        session.setCancelledBy(actor);
        session.setCancelledAt(Instant.now());
        session.setCancelReason(reason);
        FinanceBankReconciliationSession saved = sessionRepository.saveAndFlush(session);

        // Release ONLY this cancelled session's draft import & match claims
        jdbcTemplate.update(
                """
                UPDATE finance_bank_reconciliation_session_imports
                SET claim_active = FALSE
                WHERE session_id = :sessionId
                  AND property_id = :propertyId
                  AND bank_account_id = :bankAccountId
                  AND claim_active = TRUE
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId)
        );
        jdbcTemplate.update(
                """
                UPDATE finance_bank_reconciliation_session_matches
                SET claim_active = FALSE
                WHERE session_id = :sessionId
                  AND property_id = :propertyId
                  AND bank_account_id = :bankAccountId
                  AND claim_active = TRUE
                """,
                new MapSqlParameterSource()
                        .addValue("sessionId", sessionId)
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId)
        );

        appendAuditEvent(
                propertyId,
                "BANK_RECONCILIATION_SESSION_CANCELLED",
                sessionId,
                actor,
                String.format(
                        Locale.ROOT,
                        "{\"sessionId\":\"%s\",\"bankAccountId\":\"%s\",\"reason\":\"%s\"}",
                        sessionId,
                        bankAccountId,
                        escapeJsonString(reason)
                )
        );
        return loadFullSessionResponse(saved, false);
    }

    private void validateStatementChain(
            FinanceBankReconciliationSession session,
            List<AttachedImportSummary> imports,
            List<String> blockers
    ) {
        AttachedImportSummary first = imports.get(0);
        if (first.getOpeningBalance().compareTo(session.getStatementOpeningBalance()) != 0) {
            blockers.add("Attached statement opening balance (" + first.getOpeningBalance().toPlainString()
                    + ") does not match session statementOpeningBalance (" + session.getStatementOpeningBalance().toPlainString() + ").");
        }
        if (first.getStatementFrom().isAfter(session.getPeriodStart())) {
            blockers.add("Statement coverage gap at start of period (" + session.getPeriodStart() + " to " + first.getStatementFrom().minusDays(1) + ").");
        }

        for (int i = 1; i < imports.size(); i++) {
            AttachedImportSummary prev = imports.get(i - 1);
            AttachedImportSummary curr = imports.get(i);
            if (!curr.getStatementFrom().equals(prev.getStatementTo().plusDays(1))) {
                blockers.add("Statement date gap or overlap between " + prev.getStatementTo() + " and " + curr.getStatementFrom() + ".");
            }
            if (curr.getOpeningBalance().compareTo(prev.getClosingBalance()) != 0) {
                blockers.add("Statement balance continuity mismatch between consecutive imports ("
                        + prev.getClosingBalance().toPlainString() + " vs " + curr.getOpeningBalance().toPlainString() + ").");
            }
        }

        AttachedImportSummary last = imports.get(imports.size() - 1);
        if (last.getStatementTo().isBefore(session.getPeriodEnd())) {
            blockers.add("Statement coverage gap at end of period (" + last.getStatementTo().plusDays(1) + " to " + session.getPeriodEnd() + ").");
        }
        if (last.getClosingBalance().compareTo(session.getStatementClosingBalance()) != 0) {
            blockers.add("Attached statement closing balance (" + last.getClosingBalance().toPlainString()
                    + ") does not match session statementClosingBalance (" + session.getStatementClosingBalance().toPlainString() + ").");
        }
    }

    private void validateClassificationCombo(FinanceReconciliationDraftClassificationRequest req) {
        if (req.getSourceDomain() == ReconciliationClassificationSourceDomain.GL_LINE) {
            if (req.getJournalLineId() == null || req.getStatementLineId() != null) {
                throw new BusinessValidationException("GL_LINE classification requires journalLineId and null statementLineId.");
            }
            switch (req.getClassification()) {
                case DEPOSIT_IN_TRANSIT, UNPRESENTED_PAYMENT, GL_ERROR_DISPUTED -> {
                    if (req.getPairedJournalLineId() != null) {
                        throw new BusinessValidationException("pairedJournalLineId is only valid for REVERSAL_UNMATCHED_GL.");
                    }
                }
                case REVERSAL_UNMATCHED_GL -> {
                    if (req.getPairedJournalLineId() == null || req.getPairedJournalLineId().equals(req.getJournalLineId())) {
                        throw new BusinessValidationException("REVERSAL_UNMATCHED_GL requires a distinct pairedJournalLineId.");
                    }
                }
                default -> throw new BusinessValidationException("Invalid classification " + req.getClassification() + " for GL_LINE.");
            }
        } else {
            if (req.getStatementLineId() == null || req.getJournalLineId() != null) {
                throw new BusinessValidationException("STATEMENT_LINE classification requires statementLineId and null journalLineId.");
            }
            switch (req.getClassification()) {
                case UNRECORDED_BANK_CREDIT, UNRECORDED_BANK_DEBIT, BANK_ERROR_DISPUTED,
                        DUPLICATE_CONFIRMED_LEGITIMATE, DUPLICATE_CONFIRMED_IMPORT_ERROR -> {}
                default -> throw new BusinessValidationException("Invalid classification " + req.getClassification() + " for STATEMENT_LINE.");
            }
        }
    }

    private FinanceBankAccount requireBankAccountInProperty(UUID propertyId, UUID bankAccountId) {
        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }
        return bankAccountRepository.findByIdAndPropertyId(bankAccountId, propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Bank account not found with id: " + bankAccountId));
    }

    private FinanceBankReconciliationSession requireSession(UUID propertyId, UUID bankAccountId, UUID sessionId) {
        return sessionRepository.findByIdAndPropertyIdAndBankAccountId(sessionId, propertyId, bankAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Reconciliation session not found with id: " + sessionId));
    }

    private void lockBankAccount(UUID propertyId, UUID bankAccountId) {
        jdbcTemplate.queryForObject(
                "SELECT id FROM finance_bank_accounts WHERE id = :bankAccountId AND property_id = :propertyId FOR UPDATE",
                new MapSqlParameterSource()
                        .addValue("bankAccountId", bankAccountId)
                        .addValue("propertyId", propertyId),
                UUID.class
        );
    }

    private FinanceReconciliationSessionResponse loadFullSessionResponse(FinanceBankReconciliationSession s, boolean replayed) {
        FinanceReconciliationSessionResponse r = new FinanceReconciliationSessionResponse();
        r.setId(s.getId());
        r.setPropertyId(s.getPropertyId());
        r.setBankAccountId(s.getBankAccountId());
        r.setGlAccountId(s.getGlAccountId());
        r.setCurrency(s.getCurrency());
        r.setPeriodStart(s.getPeriodStart());
        r.setPeriodEnd(s.getPeriodEnd());
        r.setStatementOpeningBalance(s.getStatementOpeningBalance());
        r.setStatementClosingBalance(s.getStatementClosingBalance());
        r.setStatus(s.getStatus());
        r.setNotes(s.getNotes());
        r.setCreatedBy(s.getCreatedBy());
        r.setCreatedAt(s.getCreatedAt());
        r.setCancelledBy(s.getCancelledBy());
        r.setCancelledAt(s.getCancelledAt());
        r.setCancelReason(s.getCancelReason());
        r.setReplayed(replayed);
        r.setAttachedImports(loadAttachedImports(s.getId()));
        r.setAttachedMatches(loadAttachedMatches(s.getId()));
        r.setClassifications(loadDraftClassifications(s.getId()));
        return r;
    }

    private List<AttachedImportSummary> loadAttachedImports(UUID sessionId) {
        return jdbcTemplate.query(
                """
                SELECT si.id AS import_batch_id,
                       si.statement_from,
                       si.statement_to,
                       si.opening_balance,
                       si.closing_balance,
                       si.line_count,
                       si_claim.attached_by,
                       si_claim.attached_at
                FROM finance_bank_reconciliation_session_imports si_claim
                JOIN finance_bank_statement_imports si ON si.id = si_claim.import_batch_id
                WHERE si_claim.session_id = :sessionId
                  AND si_claim.claim_active = TRUE
                ORDER BY si.statement_from ASC, si.statement_to ASC, si.id ASC
                """,
                new MapSqlParameterSource("sessionId", sessionId),
                (rs, rowNum) -> {
                    AttachedImportSummary item = new AttachedImportSummary();
                    item.setImportBatchId(rs.getObject("import_batch_id", UUID.class));
                    item.setStatementFrom(rs.getDate("statement_from").toLocalDate());
                    item.setStatementTo(rs.getDate("statement_to").toLocalDate());
                    item.setOpeningBalance(rs.getBigDecimal("opening_balance"));
                    item.setClosingBalance(rs.getBigDecimal("closing_balance"));
                    item.setLineCount(rs.getInt("line_count"));
                    item.setAttachedBy(rs.getString("attached_by"));
                    item.setAttachedAt(rs.getTimestamp("attached_at").toInstant());
                    return item;
                }
        );
    }

    private List<AttachedMatchSummary> loadAttachedMatches(UUID sessionId) {
        return jdbcTemplate.query(
                """
                SELECT m.id AS match_id,
                       m.statement_line_id,
                       m.journal_line_id,
                       m.matched_amount,
                       m.status AS match_status,
                       sm.attached_by,
                       sm.attached_at
                FROM finance_bank_reconciliation_session_matches sm
                JOIN finance_bank_reconciliation_matches m ON m.id = sm.match_id
                WHERE sm.session_id = :sessionId
                  AND sm.claim_active = TRUE
                ORDER BY sm.attached_at ASC, sm.id ASC
                """,
                new MapSqlParameterSource("sessionId", sessionId),
                (rs, rowNum) -> {
                    AttachedMatchSummary item = new AttachedMatchSummary();
                    item.setMatchId(rs.getObject("match_id", UUID.class));
                    item.setStatementLineId(rs.getObject("statement_line_id", UUID.class));
                    item.setJournalLineId(rs.getObject("journal_line_id", UUID.class));
                    item.setMatchedAmount(rs.getBigDecimal("matched_amount"));
                    item.setMatchStatus(rs.getString("match_status"));
                    item.setAttachedBy(rs.getString("attached_by"));
                    item.setAttachedAt(rs.getTimestamp("attached_at").toInstant());
                    return item;
                }
        );
    }

    private List<DraftClassificationSummary> loadDraftClassifications(UUID sessionId) {
        return jdbcTemplate.query(
                """
                SELECT id,
                       source_domain,
                       statement_line_id,
                       journal_line_id,
                       classification,
                       notes,
                       classified_by,
                       classified_at
                FROM finance_bank_reconciliation_draft_classifications
                WHERE session_id = :sessionId
                ORDER BY classified_at ASC, id ASC
                """,
                new MapSqlParameterSource("sessionId", sessionId),
                (rs, rowNum) -> {
                    DraftClassificationSummary item = new DraftClassificationSummary();
                    item.setId(rs.getObject("id", UUID.class));
                    item.setSourceDomain(rs.getString("source_domain"));
                    item.setStatementLineId(rs.getObject("statement_line_id", UUID.class));
                    item.setJournalLineId(rs.getObject("journal_line_id", UUID.class));
                    item.setClassification(rs.getString("classification"));
                    item.setNotes(rs.getString("notes"));
                    item.setClassifiedBy(rs.getString("classified_by"));
                    item.setClassifiedAt(rs.getTimestamp("classified_at").toInstant());
                    return item;
                }
        );
    }

    private Pageable buildPageable(Integer pageRaw, Integer sizeRaw) {
        int page = pageRaw == null ? DEFAULT_PAGE : pageRaw;
        int size = sizeRaw == null ? DEFAULT_SIZE : sizeRaw;
        if (page < 0) {
            throw new BusinessValidationException("Parameter 'page' must be >= 0.");
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new BusinessValidationException("Parameter 'size' must be between 1 and " + MAX_SIZE + ".");
        }
        return PageRequest.of(page, size);
    }

    private BigDecimal requireExactScale2(BigDecimal value, String fieldName) {
        BigDecimal normalized = value.stripTrailingZeros();
        if (normalized.scale() > 2) {
            throw new BusinessValidationException(fieldName + " must have at most 2 decimal places.");
        }
        BigDecimal scaled = value.setScale(2, RoundingMode.UNNECESSARY);
        if (scaled.abs().compareTo(MAX_MONETARY) > 0) {
            throw new BusinessValidationException(fieldName + " exceeds NUMERIC(18,2) range.");
        }
        return scaled;
    }

    private void appendAuditEvent(UUID propertyId, String eventType, UUID aggregateId, String actor, String payload) {
        jdbcTemplate.update(
                """
                INSERT INTO finance_audit_events
                    (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
                VALUES
                    (:propertyId, :eventType, 'BANK_RECONCILIATION_SESSION', :aggregateId, CAST(:payload AS jsonb), :performedBy)
                """,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("eventType", eventType)
                        .addValue("aggregateId", aggregateId)
                        .addValue("payload", payload)
                        .addValue("performedBy", actor)
        );
    }

    private String normalizeIdempotencyKey(String raw) {
        String trimmed = normalizeOptional(raw);
        if (trimmed == null) {
            throw new BusinessValidationException("Idempotency-Key header is required.");
        }
        if (trimmed.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters.");
        }
        return trimmed;
    }

    private String normalizeOptional(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) {
                hex.append(String.format("%02x", b));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", e);
        }
    }

    private String escapeJsonString(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '\\' -> sb.append("\\\\");
                case '"' -> sb.append("\\\"");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format(Locale.ROOT, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        return sb.toString();
    }

    private String resolveActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            return "system";
        }
        return auth.getName();
    }

    @Override
    @Transactional
    public FinanceReconciliationSnapshotResponse finalizeSession(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            String idempotencyKeyRaw
    ) {
        String idempotencyKey = normalizeIdempotencyKey(idempotencyKeyRaw);
        requireBankAccountInProperty(propertyId, bankAccountId);
        requireSession(propertyId, bankAccountId, sessionId);
        String actor = resolveActor();

        if (reconciliationJdbcTemplate == null) {
            throw new ResponseStatusException(
                    HttpStatus.SERVICE_UNAVAILABLE,
                    "Bank reconciliation finalization is unavailable until the dedicated database role is configured.");
        }

        Boolean replayed;
        try {
            replayed = reconciliationJdbcTemplate.queryForObject(
                    """
                    SELECT fn_finalize_bank_reconciliation_session(
                        :propertyId,
                        :bankAccountId,
                        :sessionId,
                        :idempotencyKey,
                        :actor
                    )
                    """,
                    new MapSqlParameterSource()
                            .addValue("propertyId", propertyId)
                            .addValue("bankAccountId", bankAccountId)
                            .addValue("sessionId", sessionId)
                            .addValue("idempotencyKey", idempotencyKey)
                            .addValue("actor", actor),
                    Boolean.class
            );
        } catch (DataAccessException ex) {
            // Never expose database error text (SQL, values or internal identifiers) to API clients.
            // Only recognized business validation errors may be converted into a 4xx response.
            Throwable cause = ex.getMostSpecificCause();
            String sqlState = cause instanceof SQLException sqlEx ? sqlEx.getSQLState() : null;
            if ("23505".equals(sqlState)) {
                throw new DuplicateResourceException(
                        "Reconciliation finalization conflicts with an existing record.");
            }
            if ("PMS01".equals(sqlState)) {
                throw new BusinessValidationException(
                        "Reconciliation cannot be finalized. Refresh the readiness check and resolve any blockers.");
            }
            // Unexpected SQL errors, permission failures, deadlocks, and audit failures
            // must retain their cause and reach the centralized database error handler.
            throw ex;
        }

        entityManager.clear();
        FinanceBankReconciliationSession finalized = requireSession(propertyId, bankAccountId, sessionId);
        return loadSnapshotResponse(finalized, Boolean.TRUE.equals(replayed));
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceReconciliationSnapshotResponse getSnapshot(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId
    ) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        FinanceBankReconciliationSession session = requireSession(propertyId, bankAccountId, sessionId);
        if (session.getStatus() != ReconciliationSessionStatus.FINALIZED) {
            throw new BusinessValidationException("Reconciliation session " + sessionId + " is not finalized.");
        }
        return loadSnapshotResponse(session, false);
    }

    private FinanceReconciliationSnapshotResponse loadSnapshotResponse(
            FinanceBankReconciliationSession s,
            boolean replayed
    ) {
        FinanceReconciliationSnapshotResponse resp = new FinanceReconciliationSnapshotResponse();
        resp.setSessionId(s.getId());
        resp.setPropertyId(s.getPropertyId());
        resp.setBankAccountId(s.getBankAccountId());
        resp.setGlAccountId(s.getGlAccountId());
        resp.setCurrency(s.getCurrency());
        resp.setPeriodStart(s.getPeriodStart());
        resp.setPeriodEnd(s.getPeriodEnd());
        resp.setStatus(s.getStatus());
        resp.setStatementOpeningBalance(s.getStatementOpeningBalance());
        resp.setStatementClosingBalance(s.getStatementClosingBalance());
        resp.setActualGlBookBalance(s.getActualGlBookBalance());
        resp.setVerifiedDepositsInTransitTotal(s.getVerifiedDepositsInTransitTotal());
        resp.setVerifiedUnpresentedPaymentsTotal(s.getVerifiedUnpresentedPaymentsTotal());
        resp.setAdjustedBankBalance(s.getAdjustedBankBalance());
        resp.setReconciledDifference(s.getReconciledDifference());
        resp.setFinalizedBy(s.getFinalizedBy());
        resp.setFinalizedAt(s.getFinalizedAt());
        resp.setFinalizationIdempotencyKey(s.getFinalizationIdempotencyKey());
        resp.setReplayed(replayed);
        resp.setAttachedImports(loadAttachedImports(s.getId()));
        resp.setFinalizedMatches(loadAttachedMatches(s.getId()));

        List<OutstandingItemSnapshot> ois = jdbcTemplate.query(
                """
                SELECT id, origin_session_id, root_outstanding_item_id, carried_from_outstanding_item_id,
                       journal_line_id, paired_journal_line_id, classification, item_amount, created_at
                FROM finance_bank_reconciliation_outstanding_items
                WHERE origin_session_id = :sessionId
                ORDER BY created_at ASC, id ASC
                """,
                new MapSqlParameterSource("sessionId", s.getId()),
                (rs, rowNum) -> {
                    OutstandingItemSnapshot item = new OutstandingItemSnapshot();
                    item.setId(rs.getObject("id", UUID.class));
                    item.setOriginSessionId(rs.getObject("origin_session_id", UUID.class));
                    item.setRootOutstandingItemId(rs.getObject("root_outstanding_item_id", UUID.class));
                    item.setCarriedFromOutstandingItemId(rs.getObject("carried_from_outstanding_item_id", UUID.class));
                    item.setJournalLineId(rs.getObject("journal_line_id", UUID.class));
                    item.setPairedJournalLineId(rs.getObject("paired_journal_line_id", UUID.class));
                    item.setClassification(rs.getString("classification"));
                    item.setItemAmount(rs.getBigDecimal("item_amount"));
                    item.setCreatedAt(rs.getTimestamp("created_at").toInstant());
                    return item;
                }
        );
        resp.setOutstandingItems(ois);

        List<ItemResolutionSnapshot> resolutions = jdbcTemplate.query(
                """
                SELECT id, outstanding_item_id, resolved_in_session_id, resolution_type,
                       journal_line_id, resolved_amount, carried_to_item_id, clearing_match_id, resolved_at
                FROM finance_bank_reconciliation_item_resolutions
                WHERE resolved_in_session_id = :sessionId
                ORDER BY resolved_at ASC, id ASC
                """,
                new MapSqlParameterSource("sessionId", s.getId()),
                (rs, rowNum) -> {
                    ItemResolutionSnapshot r = new ItemResolutionSnapshot();
                    r.setId(rs.getObject("id", UUID.class));
                    r.setOutstandingItemId(rs.getObject("outstanding_item_id", UUID.class));
                    r.setResolvedInSessionId(rs.getObject("resolved_in_session_id", UUID.class));
                    r.setResolutionType(rs.getString("resolution_type"));
                    r.setJournalLineId(rs.getObject("journal_line_id", UUID.class));
                    r.setResolvedAmount(rs.getBigDecimal("resolved_amount"));
                    r.setCarriedToItemId(rs.getObject("carried_to_item_id", UUID.class));
                    r.setClearingMatchId(rs.getObject("clearing_match_id", UUID.class));
                    r.setResolvedAt(rs.getTimestamp("resolved_at").toInstant());
                    return r;
                }
        );
        resp.setItemResolutions(resolutions);

        List<DuplicateDispositionSnapshot> dups = jdbcTemplate.query(
                """
                SELECT statement_line_id, classification, notes, classified_by, classified_at
                FROM finance_bank_reconciliation_draft_classifications
                WHERE session_id = :sessionId
                  AND classification = 'DUPLICATE_CONFIRMED_LEGITIMATE'
                ORDER BY classified_at ASC, id ASC
                """,
                new MapSqlParameterSource("sessionId", s.getId()),
                (rs, rowNum) -> {
                    DuplicateDispositionSnapshot d = new DuplicateDispositionSnapshot();
                    d.setStatementLineId(rs.getObject("statement_line_id", UUID.class));
                    d.setClassification(rs.getString("classification"));
                    d.setNotes(rs.getString("notes"));
                    d.setClassifiedBy(rs.getString("classified_by"));
                    d.setClassifiedAt(rs.getTimestamp("classified_at").toInstant());
                    return d;
                }
        );
        resp.setDuplicateDispositions(dups);
        return resp;
    }

    private record ExistingClassRow(UUID id, String classification, String notes, UUID pairedJournalLineId) {}
    private record ImportRow(UUID id, String status, String currency, LocalDate from, LocalDate to) {}
    private record MatchEligibilityRow(UUID id, String status, UUID importBatchId, LocalDate accountingDate) {}
    private record StmtClassRow(UUID id, String direction, UUID importBatchId) {}
    private record GlClassRow(UUID id, BigDecimal debitAmount, BigDecimal creditAmount, String status, LocalDate accountingDate) {}
    private record OpenStmtPreviewRow(UUID id, String direction, BigDecimal amount, String classification, int fingerprintCount) {}
    private record OpenGlPreviewRow(UUID id, BigDecimal debitAmount, BigDecimal creditAmount, String classification) {}
}
