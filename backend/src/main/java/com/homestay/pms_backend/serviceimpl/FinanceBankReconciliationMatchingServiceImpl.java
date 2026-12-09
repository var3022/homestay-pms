package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceReconciliationMatchConfirmRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationUnmatchRequest;
import com.homestay.pms_backend.dto.response.FinanceReconciliationMatchResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSuggestionResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSuggestionResponse.CandidateJournalLine;
import com.homestay.pms_backend.entity.FinanceBankAccount;
import com.homestay.pms_backend.entity.FinanceBankReconciliationMatch;
import com.homestay.pms_backend.enums.ReconciliationMatchStatus;
import com.homestay.pms_backend.enums.StatementLineDirection;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.DuplicateResourceException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.FinanceBankAccountRepository;
import com.homestay.pms_backend.repository.FinanceBankReconciliationMatchRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.service.FinanceBankReconciliationMatchingService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class FinanceBankReconciliationMatchingServiceImpl implements FinanceBankReconciliationMatchingService {

    private static final int DEFAULT_PAGE = 0;
    private static final int DEFAULT_SIZE = 25;
    private static final int MAX_SIZE = 100;

    private final FinanceBankReconciliationMatchRepository matchRepository;
    private final FinanceBankAccountRepository bankAccountRepository;
    private final PropertyRepository propertyRepository;
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final TransactionTemplate writeTemplate;
    private final TransactionTemplate readNewTemplate;

    @Autowired
    public FinanceBankReconciliationMatchingServiceImpl(
            FinanceBankReconciliationMatchRepository matchRepository,
            FinanceBankAccountRepository bankAccountRepository,
            PropertyRepository propertyRepository,
            NamedParameterJdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager
    ) {
        this.matchRepository = Objects.requireNonNull(matchRepository);
        this.bankAccountRepository = Objects.requireNonNull(bankAccountRepository);
        this.propertyRepository = Objects.requireNonNull(propertyRepository);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        Objects.requireNonNull(transactionManager);
        this.writeTemplate = new TransactionTemplate(transactionManager);
        this.readNewTemplate = new TransactionTemplate(transactionManager);
        this.readNewTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.readNewTemplate.setReadOnly(true);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<FinanceReconciliationSuggestionResponse> listSuggestions(
            UUID propertyId,
            UUID bankAccountId,
            Integer pageRaw,
            Integer sizeRaw
    ) {
        FinanceBankAccount bankAccount = requireBankAccountInProperty(propertyId, bankAccountId);
        Pageable pageable = buildPageable(pageRaw, sizeRaw);

        String countSql = """
                SELECT COUNT(*)
                FROM finance_bank_statement_lines sl
                JOIN finance_bank_statement_imports si ON si.id = sl.import_batch_id
                WHERE sl.property_id = :propertyId
                  AND sl.bank_account_id = :bankAccountId
                  AND si.status = 'SEALED'
                  AND NOT EXISTS (
                      SELECT 1
                      FROM finance_bank_reconciliation_matches m
                      WHERE m.statement_line_id = sl.id
                        AND m.status IN ('DRAFT_CONFIRMED', 'FINALIZED')
                  )
                """;
        Long total = jdbcTemplate.queryForObject(
                countSql,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId),
                Long.class
        );
        long totalCount = total == null ? 0L : total;
        if (totalCount == 0L || (long) pageable.getPageNumber() * pageable.getPageSize() >= totalCount) {
            return new PageImpl<>(List.of(), pageable, totalCount);
        }

        String stmtSql = """
                SELECT sl.id,
                       sl.import_batch_id,
                       sl.line_sequence,
                       sl.transaction_date,
                       sl.value_date,
                       sl.direction,
                       sl.amount,
                       sl.bank_reference,
                       sl.narration,
                       (
                           SELECT COUNT(*)
                           FROM finance_bank_statement_lines sl2
                           JOIN finance_bank_statement_imports si2 ON si2.id = sl2.import_batch_id
                           WHERE sl2.property_id = :propertyId
                             AND sl2.bank_account_id = :bankAccountId
                             AND si2.status = 'SEALED'
                             AND sl2.row_fingerprint = sl.row_fingerprint
                       ) AS fp_count
                FROM finance_bank_statement_lines sl
                JOIN finance_bank_statement_imports si ON si.id = sl.import_batch_id
                WHERE sl.property_id = :propertyId
                  AND sl.bank_account_id = :bankAccountId
                  AND si.status = 'SEALED'
                  AND NOT EXISTS (
                      SELECT 1
                      FROM finance_bank_reconciliation_matches m
                      WHERE m.statement_line_id = sl.id
                        AND m.status IN ('DRAFT_CONFIRMED', 'FINALIZED')
                  )
                ORDER BY sl.transaction_date ASC, sl.line_sequence ASC, sl.id ASC
                LIMIT :limit OFFSET :offset
                """;
        List<UnmatchedStmtRow> stmtRows = jdbcTemplate.query(
                stmtSql,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId)
                        .addValue("limit", pageable.getPageSize())
                        .addValue("offset", pageable.getOffset()),
                (rs, rowNum) -> new UnmatchedStmtRow(
                        rs.getObject("id", UUID.class),
                        rs.getObject("import_batch_id", UUID.class),
                        rs.getInt("line_sequence"),
                        rs.getDate("transaction_date").toLocalDate(),
                        rs.getDate("value_date").toLocalDate(),
                        StatementLineDirection.valueOf(rs.getString("direction")),
                        rs.getBigDecimal("amount"),
                        rs.getString("bank_reference"),
                        rs.getString("narration"),
                        rs.getInt("fp_count")
                )
        );

        String glSql = """
                SELECT jl.id AS journal_line_id,
                       je.id AS journal_entry_id,
                       je.entry_number,
                       je.accounting_date,
                       je.transaction_date,
                       jl.line_number,
                       je.entry_type,
                       je.status AS entry_status,
                       je.reversal_of_entry_id,
                       je.reversed_by_entry_id,
                       jl.debit_amount,
                       jl.credit_amount,
                       je.reference,
                       COALESCE(jl.description, je.description) AS description
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
                WHERE jl.property_id = :propertyId
                  AND jl.account_id = :glAccountId
                  AND je.status IN ('POSTED', 'REVERSED')
                  AND je.currency = :currency
                  AND NOT EXISTS (
                      SELECT 1
                      FROM finance_bank_reconciliation_matches m
                      WHERE m.journal_line_id = jl.id
                        AND m.status IN ('DRAFT_CONFIRMED', 'FINALIZED')
                  )
                ORDER BY je.accounting_date ASC, je.entry_number ASC, jl.line_number ASC, jl.id ASC
                """;
        List<UnmatchedGlRow> glRows = jdbcTemplate.query(
                glSql,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("glAccountId", bankAccount.getGlAccountId())
                        .addValue("currency", bankAccount.getCurrency()),
                (rs, rowNum) -> new UnmatchedGlRow(
                        rs.getObject("journal_line_id", UUID.class),
                        rs.getObject("journal_entry_id", UUID.class),
                        rs.getString("entry_number"),
                        rs.getDate("accounting_date").toLocalDate(),
                        rs.getDate("transaction_date").toLocalDate(),
                        rs.getInt("line_number"),
                        rs.getString("entry_type"),
                        rs.getString("entry_status"),
                        rs.getObject("reversal_of_entry_id", UUID.class),
                        rs.getObject("reversed_by_entry_id", UUID.class),
                        rs.getBigDecimal("debit_amount"),
                        rs.getBigDecimal("credit_amount"),
                        rs.getString("reference"),
                        rs.getString("description")
                )
        );

        List<FinanceReconciliationSuggestionResponse> content = new ArrayList<>(stmtRows.size());
        for (UnmatchedStmtRow stmt : stmtRows) {
            FinanceReconciliationSuggestionResponse item = new FinanceReconciliationSuggestionResponse();
            item.setStatementLineId(stmt.id());
            item.setImportBatchId(stmt.importBatchId());
            item.setLineSequence(stmt.lineSequence());
            item.setTransactionDate(stmt.transactionDate());
            item.setValueDate(stmt.valueDate());
            item.setDirection(stmt.direction());
            item.setAmount(stmt.amount());
            item.setBankReference(stmt.bankReference());
            item.setNarration(stmt.narration());
            item.setDuplicateEvidenceWarning(stmt.fingerprintCount() > 1);
            item.setDuplicateEvidenceCount(stmt.fingerprintCount());

            List<CandidateJournalLine> candidates = new ArrayList<>();
            for (UnmatchedGlRow gl : glRows) {
                boolean matchesDirectionAndAmount = stmt.direction() == StatementLineDirection.CREDIT
                        ? gl.debitAmount().compareTo(stmt.amount()) == 0 && gl.creditAmount().compareTo(BigDecimal.ZERO) == 0
                        : gl.creditAmount().compareTo(stmt.amount()) == 0 && gl.debitAmount().compareTo(BigDecimal.ZERO) == 0;
                if (!matchesDirectionAndAmount) {
                    continue;
                }
                long dateDelta = Math.abs(ChronoUnit.DAYS.between(stmt.transactionDate(), gl.accountingDate()));
                boolean refMatch = isReferenceSimilar(stmt.bankReference(), gl.reference(), stmt.narration());
                int score = scoreCandidate(dateDelta, refMatch);

                CandidateJournalLine cand = new CandidateJournalLine();
                cand.setJournalLineId(gl.journalLineId());
                cand.setJournalEntryId(gl.journalEntryId());
                cand.setEntryNumber(gl.entryNumber());
                cand.setAccountingDate(gl.accountingDate());
                cand.setTransactionDate(gl.transactionDate());
                cand.setLineNumber(gl.lineNumber());
                cand.setEntryType(gl.entryType());
                cand.setEntryStatus(gl.entryStatus());
                cand.setReversalOfEntryId(gl.reversalOfEntryId());
                cand.setReversedByEntryId(gl.reversedByEntryId());
                cand.setDebitAmount(gl.debitAmount());
                cand.setCreditAmount(gl.creditAmount());
                cand.setReference(gl.reference());
                cand.setDescription(gl.description());
                cand.setScore(score);
                cand.setDateDeltaDays(dateDelta);
                cand.setReferenceMatched(refMatch);
                candidates.add(cand);
            }
            candidates.sort(Comparator
                    .comparingInt(CandidateJournalLine::getScore).reversed()
                    .thenComparingLong(CandidateJournalLine::getDateDeltaDays)
                    .thenComparing(CandidateJournalLine::getAccountingDate)
                    .thenComparing(CandidateJournalLine::getEntryNumber)
                    .thenComparingInt(CandidateJournalLine::getLineNumber));
            item.setCandidates(candidates);
            content.add(item);
        }

        return new PageImpl<>(content, pageable, totalCount);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<FinanceReconciliationMatchResponse> listMatches(
            UUID propertyId,
            UUID bankAccountId,
            ReconciliationMatchStatus status,
            Integer pageRaw,
            Integer sizeRaw
    ) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        Pageable pageable = buildPageable(pageRaw, sizeRaw);
        Page<FinanceBankReconciliationMatch> pageResult = status == null
                ? matchRepository.findByPropertyIdAndBankAccountIdOrderByConfirmedAtDescIdAsc(propertyId, bankAccountId, pageable)
                : matchRepository.findByPropertyIdAndBankAccountIdAndStatusOrderByConfirmedAtDescIdAsc(
                        propertyId, bankAccountId, status, pageable
                );
        return pageResult.map(m -> toResponse(m, false));
    }

    @Override
    public FinanceReconciliationMatchResponse confirmMatch(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKeyRaw,
            FinanceReconciliationMatchConfirmRequest request
    ) {
        String idempotencyKey = normalizeIdempotencyKey(idempotencyKeyRaw);
        if (request == null || request.getStatementLineId() == null || request.getJournalLineId() == null) {
            throw new BusinessValidationException("statementLineId and journalLineId are required.");
        }
        String notes = normalizeOptional(request.getMatchNotes());
        String fingerprint = sha256Hex(
                propertyId + "|" + bankAccountId + "|" + request.getStatementLineId() + "|"
                        + request.getJournalLineId() + "|" + (notes == null ? "" : notes)
        );

        try {
            return writeTemplate.execute(tx -> executeConfirmMatch(
                    propertyId, bankAccountId, idempotencyKey, fingerprint, request, notes
            ));
        } catch (DataIntegrityViolationException ex) {
            Optional<FinanceReconciliationMatchResponse> replayed = readNewTemplate.execute(tx -> {
                Optional<FinanceBankReconciliationMatch> existing = matchRepository
                        .findByPropertyIdAndBankAccountIdAndIdempotencyKey(propertyId, bankAccountId, idempotencyKey);
                if (existing.isPresent()) {
                    FinanceBankReconciliationMatch match = existing.get();
                    if (!match.getRequestFingerprint().equals(fingerprint)) {
                        throw new DuplicateResourceException(
                                "Idempotency-Key was already used with a different match payload."
                        );
                    }
                    if (match.getStatus() == ReconciliationMatchStatus.UNMATCHED) {
                        throw new DuplicateResourceException(
                                "Idempotency-Key belongs to an unmatched record; supply a new Idempotency-Key to re-match."
                        );
                    }
                    return Optional.of(toResponse(match, true));
                }
                return Optional.empty();
            });
            if (replayed != null && replayed.isPresent()) {
                return replayed.get();
            }
            throw new DuplicateResourceException(
                    "Statement line or journal line is already actively matched or conflicts with an existing confirmation."
            );
        }
    }

    private FinanceReconciliationMatchResponse executeConfirmMatch(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey,
            String fingerprint,
            FinanceReconciliationMatchConfirmRequest request,
            String notes
    ) {
        FinanceBankAccount bankAccount = requireBankAccountInProperty(propertyId, bankAccountId);
        if (!bankAccount.isActive()) {
            throw new BusinessValidationException(
                    "Cannot confirm reconciliation matches on inactive bank account " + bankAccountId + "."
            );
        }

        // Acquire row-level lock on the bank account (pms_app holds UPDATE on finance_bank_accounts)
        jdbcTemplate.queryForObject(
                "SELECT id FROM finance_bank_accounts WHERE id = :bankAccountId AND property_id = :propertyId FOR UPDATE",
                new MapSqlParameterSource()
                        .addValue("bankAccountId", bankAccountId)
                        .addValue("propertyId", propertyId),
                UUID.class
        );

        Optional<FinanceBankReconciliationMatch> existingByKey = matchRepository
                .findByPropertyIdAndBankAccountIdAndIdempotencyKey(propertyId, bankAccountId, idempotencyKey);
        if (existingByKey.isPresent()) {
            FinanceBankReconciliationMatch existing = existingByKey.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new DuplicateResourceException(
                        "Idempotency-Key was already used with a different match payload."
                );
            }
            if (existing.getStatus() == ReconciliationMatchStatus.UNMATCHED) {
                throw new DuplicateResourceException(
                        "Idempotency-Key belongs to a previously unmatched record; supply a new Idempotency-Key to confirm a new match."
                );
            }
            return toResponse(existing, true);
        }

        // Load statement line in property + bank account scope
        String lockStmtSql = """
                SELECT sl.id, sl.direction, sl.amount, si.currency, si.status
                FROM finance_bank_statement_lines sl
                JOIN finance_bank_statement_imports si ON si.id = sl.import_batch_id
                WHERE sl.id = :stmtLineId
                  AND sl.property_id = :propertyId
                  AND sl.bank_account_id = :bankAccountId
                """;
        List<LockedStmtLine> stmtRows = jdbcTemplate.query(
                lockStmtSql,
                new MapSqlParameterSource()
                        .addValue("stmtLineId", request.getStatementLineId())
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId),
                (rs, rowNum) -> new LockedStmtLine(
                        rs.getObject("id", UUID.class),
                        StatementLineDirection.valueOf(rs.getString("direction")),
                        rs.getBigDecimal("amount"),
                        rs.getString("currency"),
                        rs.getString("status")
                )
        );
        if (stmtRows.isEmpty()) {
            throw new ResourceNotFoundException(
                    "Statement line not found for bank account: " + request.getStatementLineId()
            );
        }
        LockedStmtLine stmt = stmtRows.get(0);
        if (!"SEALED".equals(stmt.batchStatus())) {
            throw new BusinessValidationException("Statement line must belong to a SEALED import batch.");
        }
        if (!stmt.currency().equals(bankAccount.getCurrency())) {
            throw new BusinessValidationException("Statement currency does not match bank account currency.");
        }

        // Load journal line in property scope
        String lockGlSql = """
                SELECT jl.id, jl.account_id, jl.debit_amount, jl.credit_amount, je.status, je.currency
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON je.id = jl.journal_entry_id
                WHERE jl.id = :journalLineId
                  AND jl.property_id = :propertyId
                """;
        List<LockedGlLine> glRows = jdbcTemplate.query(
                lockGlSql,
                new MapSqlParameterSource()
                        .addValue("journalLineId", request.getJournalLineId())
                        .addValue("propertyId", propertyId),
                (rs, rowNum) -> new LockedGlLine(
                        rs.getObject("id", UUID.class),
                        rs.getObject("account_id", UUID.class),
                        rs.getBigDecimal("debit_amount"),
                        rs.getBigDecimal("credit_amount"),
                        rs.getString("status"),
                        rs.getString("currency")
                )
        );
        if (glRows.isEmpty()) {
            throw new ResourceNotFoundException("Journal line not found with id: " + request.getJournalLineId());
        }
        LockedGlLine gl = glRows.get(0);
        if (!gl.accountId().equals(bankAccount.getGlAccountId())) {
            throw new BusinessValidationException(
                    "Journal line does not belong to the bank account's mapped GL account."
            );
        }
        if (!"POSTED".equals(gl.entryStatus()) && !"REVERSED".equals(gl.entryStatus())) {
            throw new BusinessValidationException(
                    "Only POSTED or REVERSED journal entries are eligible for reconciliation matching."
            );
        }
        if (!gl.currency().equals(bankAccount.getCurrency())) {
            throw new BusinessValidationException("Journal currency does not match bank account currency.");
        }

        if (stmt.direction() == StatementLineDirection.CREDIT) {
            if (gl.debitAmount().compareTo(stmt.amount()) != 0 || gl.creditAmount().compareTo(BigDecimal.ZERO) != 0) {
                throw new BusinessValidationException(
                        "Statement CREDIT must match a GL DEBIT line of exact equal amount."
                );
            }
        } else {
            if (gl.creditAmount().compareTo(stmt.amount()) != 0 || gl.debitAmount().compareTo(BigDecimal.ZERO) != 0) {
                throw new BusinessValidationException(
                        "Statement DEBIT must match a GL CREDIT line of exact equal amount."
                );
            }
        }

        Integer activeConflicts = jdbcTemplate.queryForObject(
                """
                SELECT COUNT(*)
                FROM finance_bank_reconciliation_matches
                WHERE status IN ('DRAFT_CONFIRMED', 'FINALIZED')
                  AND (statement_line_id = :stmtLineId OR journal_line_id = :journalLineId)
                """,
                new MapSqlParameterSource()
                        .addValue("stmtLineId", stmt.id())
                        .addValue("journalLineId", gl.id()),
                Integer.class
        );
        if (activeConflicts != null && activeConflicts > 0) {
            throw new DuplicateResourceException(
                    "Statement line or journal line already has an active reconciliation match."
            );
        }

        Instant now = Instant.now();
        String actor = resolveActor();

        FinanceBankReconciliationMatch match = new FinanceBankReconciliationMatch();
        match.setId(UUID.randomUUID());
        match.setPropertyId(propertyId);
        match.setBankAccountId(bankAccountId);
        match.setGlAccountId(bankAccount.getGlAccountId());
        match.setStatementLineId(stmt.id());
        match.setJournalLineId(gl.id());
        match.setMatchedAmount(stmt.amount());
        match.setCurrency(bankAccount.getCurrency());
        match.setStatus(ReconciliationMatchStatus.DRAFT_CONFIRMED);
        match.setIdempotencyKey(idempotencyKey);
        match.setRequestFingerprint(fingerprint);
        match.setMatchNotes(notes);
        match.setConfirmedBy(actor);
        match.setConfirmedAt(now);

        FinanceBankReconciliationMatch saved = matchRepository.saveAndFlush(match);
        appendMatchAuditEvent(saved, "BANK_RECONCILIATION_MATCH_CONFIRMED", actor, null);
        return toResponse(saved, false);
    }

    @Override
    @Transactional
    public FinanceReconciliationMatchResponse unmatchDraftMatch(
            UUID propertyId,
            UUID bankAccountId,
            UUID matchId,
            FinanceReconciliationUnmatchRequest request
    ) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        if (request == null || request.getReason() == null || request.getReason().trim().isEmpty()) {
            throw new BusinessValidationException("A nonblank unmatch reason is required.");
        }
        // Acquire bank-account row lock in the same order as executeConfirmMatch to serialize concurrent unmatch/confirm
        jdbcTemplate.queryForObject(
                "SELECT id FROM finance_bank_accounts WHERE id = :bankAccountId AND property_id = :propertyId FOR UPDATE",
                new MapSqlParameterSource()
                        .addValue("bankAccountId", bankAccountId)
                        .addValue("propertyId", propertyId),
                UUID.class
        );
        FinanceBankReconciliationMatch match = matchRepository
                .findByIdAndPropertyIdAndBankAccountId(matchId, propertyId, bankAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Reconciliation match not found with id: " + matchId));

        if (match.getStatus() == ReconciliationMatchStatus.FINALIZED) {
            throw new DuplicateResourceException("Finalized reconciliation matches cannot be unmatched.");
        }
        if (match.getStatus() == ReconciliationMatchStatus.UNMATCHED) {
            throw new DuplicateResourceException("Reconciliation match is already unmatched.");
        }

        String actor = resolveActor();
        String reason = request.getReason().trim();
        match.setStatus(ReconciliationMatchStatus.UNMATCHED);
        match.setUnmatchedBy(actor);
        match.setUnmatchedAt(Instant.now());
        match.setUnmatchReason(reason);

        FinanceBankReconciliationMatch saved = matchRepository.saveAndFlush(match);
        // Release any active V29 draft session claim for this unmatched match
        jdbcTemplate.update(
                """
                UPDATE finance_bank_reconciliation_session_matches
                SET claim_active = FALSE
                WHERE match_id = :matchId
                  AND property_id = :propertyId
                  AND bank_account_id = :bankAccountId
                  AND claim_active = TRUE
                """,
                new MapSqlParameterSource()
                        .addValue("matchId", saved.getId())
                        .addValue("propertyId", propertyId)
                        .addValue("bankAccountId", bankAccountId)
        );
        appendMatchAuditEvent(saved, "BANK_RECONCILIATION_MATCH_UNMATCHED", actor, reason);
        return toResponse(saved, false);
    }

    private FinanceBankAccount requireBankAccountInProperty(UUID propertyId, UUID bankAccountId) {
        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }
        return bankAccountRepository.findByIdAndPropertyId(bankAccountId, propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Bank account not found with id: " + bankAccountId));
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

    private boolean isReferenceSimilar(String bankRef, String glRef, String narration) {
        String normBank = normalizeAlphaNum(bankRef);
        String normGl = normalizeAlphaNum(glRef);
        if (normBank != null && normGl != null && (normBank.contains(normGl) || normGl.contains(normBank))) {
            return true;
        }
        String normNarration = normalizeAlphaNum(narration);
        return normGl != null && normNarration != null && normGl.length() >= 4 && normNarration.contains(normGl);
    }

    private int scoreCandidate(long dateDeltaDays, boolean referenceMatched) {
        int base = referenceMatched ? 50 : 0;
        if (dateDeltaDays == 0) return base + 50;
        if (dateDeltaDays <= 2) return base + 40;
        if (dateDeltaDays <= 7) return base + 25;
        if (dateDeltaDays <= 31) return base + 10;
        return base + 1;
    }

    private String normalizeAlphaNum(String raw) {
        if (raw == null) return null;
        String cleaned = raw.replaceAll("[^A-Za-z0-9]", "").toUpperCase(Locale.ROOT);
        return cleaned.isEmpty() ? null : cleaned;
    }

    private void appendMatchAuditEvent(
            FinanceBankReconciliationMatch match,
            String eventType,
            String actor,
            String reason
    ) {
        String escapedReason = reason == null ? "" : escapeJsonString(reason);
        String payload = String.format(
                Locale.ROOT,
                "{\"matchId\":\"%s\",\"bankAccountId\":\"%s\",\"glAccountId\":\"%s\",\"statementLineId\":\"%s\",\"journalLineId\":\"%s\",\"matchedAmount\":\"%s\",\"currency\":\"%s\",\"status\":\"%s\"%s}",
                match.getId(),
                match.getBankAccountId(),
                match.getGlAccountId(),
                match.getStatementLineId(),
                match.getJournalLineId(),
                match.getMatchedAmount().toPlainString(),
                match.getCurrency(),
                match.getStatus(),
                reason == null ? "" : ",\"reason\":\"" + escapedReason + "\""
        );
        jdbcTemplate.update(
                """
                INSERT INTO finance_audit_events
                    (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
                VALUES
                    (:propertyId, :eventType, 'BANK_RECONCILIATION_MATCH', :aggregateId, CAST(:payload AS jsonb), :performedBy)
                """,
                new MapSqlParameterSource()
                        .addValue("propertyId", match.getPropertyId())
                        .addValue("eventType", eventType)
                        .addValue("aggregateId", match.getId())
                        .addValue("payload", payload)
                        .addValue("performedBy", actor)
        );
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

    private String resolveActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            return "system";
        }
        return auth.getName();
    }

    private FinanceReconciliationMatchResponse toResponse(FinanceBankReconciliationMatch m, boolean replayed) {
        FinanceReconciliationMatchResponse r = new FinanceReconciliationMatchResponse();
        r.setId(m.getId());
        r.setPropertyId(m.getPropertyId());
        r.setBankAccountId(m.getBankAccountId());
        r.setGlAccountId(m.getGlAccountId());
        r.setStatementLineId(m.getStatementLineId());
        r.setJournalLineId(m.getJournalLineId());
        r.setMatchedAmount(m.getMatchedAmount());
        r.setCurrency(m.getCurrency());
        r.setStatus(m.getStatus());
        r.setMatchNotes(m.getMatchNotes());
        r.setConfirmedBy(m.getConfirmedBy());
        r.setConfirmedAt(m.getConfirmedAt());
        r.setUnmatchedBy(m.getUnmatchedBy());
        r.setUnmatchedAt(m.getUnmatchedAt());
        r.setUnmatchReason(m.getUnmatchReason());
        r.setReplayed(replayed);
        return r;
    }

    private record UnmatchedStmtRow(
            UUID id,
            UUID importBatchId,
            int lineSequence,
            LocalDate transactionDate,
            LocalDate valueDate,
            StatementLineDirection direction,
            BigDecimal amount,
            String bankReference,
            String narration,
            int fingerprintCount
    ) {
    }

    private record UnmatchedGlRow(
            UUID journalLineId,
            UUID journalEntryId,
            String entryNumber,
            LocalDate accountingDate,
            LocalDate transactionDate,
            int lineNumber,
            String entryType,
            String entryStatus,
            UUID reversalOfEntryId,
            UUID reversedByEntryId,
            BigDecimal debitAmount,
            BigDecimal creditAmount,
            String reference,
            String description
    ) {
    }

    private record LockedStmtLine(
            UUID id,
            StatementLineDirection direction,
            BigDecimal amount,
            String currency,
            String batchStatus
    ) {
    }

    private record LockedGlLine(
            UUID id,
            UUID accountId,
            BigDecimal debitAmount,
            BigDecimal creditAmount,
            String entryStatus,
            String currency
    ) {
    }
}
