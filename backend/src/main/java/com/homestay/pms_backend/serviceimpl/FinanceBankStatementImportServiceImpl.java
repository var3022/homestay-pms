package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceBankStatementLineRequest;
import com.homestay.pms_backend.dto.request.FinanceBankStatementManualImportRequest;
import com.homestay.pms_backend.dto.response.FinanceBankStatementImportResponse;
import com.homestay.pms_backend.dto.response.FinanceBankStatementLineResponse;
import com.homestay.pms_backend.dto.response.StatementDuplicateWarningItem;
import com.homestay.pms_backend.entity.FinanceBankAccount;
import com.homestay.pms_backend.entity.FinanceBankStatementImport;
import com.homestay.pms_backend.entity.FinanceBankStatementLine;
import com.homestay.pms_backend.enums.StatementImportSource;
import com.homestay.pms_backend.enums.StatementImportStatus;
import com.homestay.pms_backend.enums.StatementLineDirection;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.DuplicateResourceException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.exception.StatementDuplicateWarningException;
import com.homestay.pms_backend.repository.FinanceBankAccountRepository;
import com.homestay.pms_backend.repository.FinanceBankStatementImportRepository;
import com.homestay.pms_backend.repository.FinanceBankStatementLineRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.service.FinanceBankStatementImportService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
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
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Service
public class FinanceBankStatementImportServiceImpl implements FinanceBankStatementImportService {

    private static final int MAX_STATEMENT_LINES = 1000;
    private static final long MAX_STATEMENT_DAYS = 366;
    private static final int DEFAULT_PAGE = 0;
    private static final int DEFAULT_SIZE = 25;
    private static final int MAX_SIZE = 100;
    private static final BigDecimal MAX_NUMERIC_18_2 = new BigDecimal("9999999999999999.99");

    private final FinanceBankStatementImportRepository importRepository;
    private final FinanceBankStatementLineRepository lineRepository;
    private final FinanceBankAccountRepository bankAccountRepository;
    private final PropertyRepository propertyRepository;
    private final NamedParameterJdbcTemplate jdbcTemplate;
    private final TransactionTemplate writeTemplate;
    private final TransactionTemplate readNewTemplate;

    @Autowired
    public FinanceBankStatementImportServiceImpl(
            FinanceBankStatementImportRepository importRepository,
            FinanceBankStatementLineRepository lineRepository,
            FinanceBankAccountRepository bankAccountRepository,
            PropertyRepository propertyRepository,
            NamedParameterJdbcTemplate jdbcTemplate,
            PlatformTransactionManager transactionManager
    ) {
        this.importRepository = Objects.requireNonNull(importRepository);
        this.lineRepository = Objects.requireNonNull(lineRepository);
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
    public FinanceBankStatementImportResponse importManualStatement(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKeyRaw,
            FinanceBankStatementManualImportRequest request
    ) {
        String idempotencyKey = normalizeIdempotencyKey(idempotencyKeyRaw);
        if (request == null) {
            throw new BusinessValidationException("Statement import request body is required.");
        }

        List<FinanceBankStatementLineRequest> sortedLines = validateAndSortLines(request);
        String requestFingerprint = computeRequestFingerprint(propertyId, bankAccountId, request, sortedLines);

        try {
            return writeTemplate.execute(status -> executeAtomicImport(
                    propertyId, bankAccountId, idempotencyKey, requestFingerprint, request, sortedLines
            ));
        } catch (DataIntegrityViolationException ex) {
            // Concurrent request hit unique constraint on idempotency_key or source_file_sha256
            Optional<FinanceBankStatementImportResponse> replayed = readNewTemplate.execute(tx -> {
                Optional<FinanceBankStatementImport> existing = importRepository
                        .findByPropertyIdAndBankAccountIdAndIdempotencyKey(propertyId, bankAccountId, idempotencyKey);
                if (existing.isPresent()) {
                    FinanceBankStatementImport batch = existing.get();
                    if (!batch.getRequestFingerprint().equals(requestFingerprint)) {
                        throw new DuplicateResourceException(
                                "Idempotency-Key was already used with a different bank statement payload."
                        );
                    }
                    if (batch.getStatus() == StatementImportStatus.SEALED) {
                        return Optional.of(toResponse(batch, List.of(), true));
                    }
                }
                return Optional.empty();
            });
            if (replayed != null && replayed.isPresent()) {
                return replayed.get();
            }
            throw new DuplicateResourceException(
                    "Bank statement import conflicts with an existing idempotency key or file checksum."
            );
        }
    }

    private FinanceBankStatementImportResponse executeAtomicImport(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey,
            String requestFingerprint,
            FinanceBankStatementManualImportRequest request,
            List<FinanceBankStatementLineRequest> sortedLines
    ) {
        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }
        FinanceBankAccount bankAccount = bankAccountRepository.findByIdAndPropertyId(bankAccountId, propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Bank account not found with id: " + bankAccountId));

        if (!bankAccount.isActive()) {
            throw new BusinessValidationException(
                    "Cannot import statements into inactive bank account " + bankAccountId + "."
            );
        }

        // Idempotency check before proceeding
        Optional<FinanceBankStatementImport> existingByKey = importRepository
                .findByPropertyIdAndBankAccountIdAndIdempotencyKey(propertyId, bankAccountId, idempotencyKey);
        if (existingByKey.isPresent()) {
            FinanceBankStatementImport existing = existingByKey.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                throw new DuplicateResourceException(
                        "Idempotency-Key was already used with a different bank statement payload."
                );
            }
            return toResponse(existing, List.of(), true);
        }

        // Validate period, currency, and arithmetic
        LocalDate from = request.getStatementFrom();
        LocalDate to = request.getStatementTo();
        if (from.isAfter(to)) {
            throw new BusinessValidationException("statementFrom cannot be after statementTo.");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_STATEMENT_DAYS) {
            throw new BusinessValidationException(
                    "Statement import period cannot exceed " + MAX_STATEMENT_DAYS + " days."
            );
        }

        String currency = request.getCurrency().trim().toUpperCase(Locale.ROOT);
        if (!currency.equals(bankAccount.getCurrency())) {
            throw new BusinessValidationException(
                    "Statement currency '" + currency + "' must match bank account currency '" + bankAccount.getCurrency() + "'."
            );
        }

        String fileSha = normalizeSha256(request.getSourceFileSha256());
        if (fileSha != null) {
            Optional<FinanceBankStatementImport> dupFile = importRepository
                    .findByPropertyIdAndBankAccountIdAndSourceFileSha256AndStatusNot(
                            propertyId, bankAccountId, fileSha, StatementImportStatus.VOIDED
                    );
            if (dupFile.isPresent()) {
                throw new DuplicateResourceException(
                        "A bank statement import with the same sourceFileSha256 already exists (batch " + dupFile.get().getId() + ")."
                );
            }
        }

        BigDecimal opening = scale2(request.getOpeningBalance());
        BigDecimal closing = scale2(request.getClosingBalance());
        BigDecimal running = opening;
        BigDecimal totalCredits = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);
        BigDecimal totalDebits = BigDecimal.ZERO.setScale(2, RoundingMode.UNNECESSARY);

        List<String> rowFingerprints = new ArrayList<>(sortedLines.size());
        for (FinanceBankStatementLineRequest line : sortedLines) {
            if (line.getTransactionDate().isBefore(from) || line.getTransactionDate().isAfter(to)) {
                throw new BusinessValidationException(
                        "Statement line " + line.getLineSequence() + " transactionDate (" + line.getTransactionDate()
                                + ") falls outside [" + from + ", " + to + "]."
                );
            }
            BigDecimal amt = scale2(line.getAmount());
            if (amt.compareTo(BigDecimal.ZERO) <= 0) {
                throw new BusinessValidationException(
                        "Statement line " + line.getLineSequence() + " amount must be strictly positive."
                );
            }
            if (line.getDirection() == StatementLineDirection.CREDIT) {
                totalCredits = ensureNumeric18_2(totalCredits.add(amt), "Total statement credits");
                running = ensureNumeric18_2(running.add(amt), "Computed running statement balance");
            } else {
                totalDebits = ensureNumeric18_2(totalDebits.add(amt), "Total statement debits");
                running = ensureNumeric18_2(running.subtract(amt), "Computed running statement balance");
            }
            if (line.getRunningStatementBalance() != null) {
                BigDecimal suppliedRunning = scale2(line.getRunningStatementBalance());
                if (suppliedRunning.compareTo(running) != 0) {
                    throw new BusinessValidationException(
                            "Statement line " + line.getLineSequence() + " runningStatementBalance ("
                                    + suppliedRunning + ") does not match computed balance (" + running + ")."
                    );
                }
            }
            rowFingerprints.add(computeRowFingerprint(bankAccountId, line, amt));
        }

        if (running.compareTo(closing) != 0) {
            throw new BusinessValidationException(
                    "Statement arithmetic mismatch: opening (" + opening + ") + credits (" + totalCredits
                            + ") - debits (" + totalDebits + ") = " + running + ", expected closing (" + closing + ")."
            );
        }

        // Duplicate transaction warning check (non-blocking once confirmed)
        List<StatementDuplicateWarningItem> warnings = detectDuplicateWarnings(
                propertyId, bankAccountId, sortedLines, rowFingerprints
        );
        if (!warnings.isEmpty() && !request.isConfirmDuplicateWarnings()) {
            throw new StatementDuplicateWarningException(
                    "Potential duplicate bank statement line(s) detected against prior sealed imports. "
                            + "Resubmit with confirmDuplicateWarnings=true to confirm legitimate repeated transactions.",
                    warnings
            );
        }

        Instant now = Instant.now();
        String actor = resolveActor();

        // Step F: Create DRAFT batch
        FinanceBankStatementImport batch = new FinanceBankStatementImport();
        batch.setId(UUID.randomUUID());
        batch.setPropertyId(propertyId);
        batch.setBankAccountId(bankAccountId);
        batch.setImportSource(StatementImportSource.MANUAL_ENTRY);
        batch.setStatementFrom(from);
        batch.setStatementTo(to);
        batch.setCurrency(currency);
        batch.setOpeningBalance(opening);
        batch.setClosingBalance(closing);
        batch.setSourceFileName(normalizeOptional(request.getSourceFileName()));
        batch.setSourceFileSha256(fileSha);
        batch.setIdempotencyKey(idempotencyKey);
        batch.setRequestFingerprint(requestFingerprint);
        batch.setLineCount(sortedLines.size());
        batch.setStatus(StatementImportStatus.DRAFT);
        batch.setImportedBy(actor);
        batch.setCreatedAt(now);
        importRepository.saveAndFlush(batch);

        // Step G: Insert statement lines
        List<FinanceBankStatementLine> lineEntities = new ArrayList<>(sortedLines.size());
        for (int i = 0; i < sortedLines.size(); i++) {
            FinanceBankStatementLineRequest src = sortedLines.get(i);
            FinanceBankStatementLine line = new FinanceBankStatementLine();
            line.setId(UUID.randomUUID());
            line.setPropertyId(propertyId);
            line.setBankAccountId(bankAccountId);
            line.setImportBatchId(batch.getId());
            line.setLineSequence(src.getLineSequence());
            line.setTransactionDate(src.getTransactionDate());
            line.setValueDate(src.getValueDate() != null ? src.getValueDate() : src.getTransactionDate());
            line.setDirection(src.getDirection());
            line.setAmount(scale2(src.getAmount()));
            line.setBankReference(normalizeOptional(src.getBankReference()));
            line.setNarration(src.getNarration().trim());
            line.setRunningStatementBalance(
                    src.getRunningStatementBalance() != null ? scale2(src.getRunningStatementBalance()) : null
            );
            line.setRowFingerprint(rowFingerprints.get(i));
            line.setCreatedAt(now);
            lineEntities.add(line);
        }
        lineRepository.saveAll(lineEntities);
        lineRepository.flush();

        // Step I: Seal batch (enforced by V27 trigger)
        batch.setStatus(StatementImportStatus.SEALED);
        batch.setSealedAt(Instant.now());
        FinanceBankStatementImport sealed = importRepository.saveAndFlush(batch);

        // Step J: Append V7 financial audit event
        appendAuditEvent(sealed, totalCredits, totalDebits, actor);

        return toResponse(sealed, warnings, false);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<FinanceBankStatementImportResponse> listStatementImports(
            UUID propertyId,
            UUID bankAccountId,
            Integer page,
            Integer size
    ) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        Pageable pageable = buildPageable(page, size);
        return importRepository
                .findByPropertyIdAndBankAccountIdOrderByStatementFromDescCreatedAtDesc(propertyId, bankAccountId, pageable)
                .map(b -> toResponse(b, List.of(), false));
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceBankStatementImportResponse getStatementImport(
            UUID propertyId,
            UUID bankAccountId,
            UUID importBatchId
    ) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        FinanceBankStatementImport batch = importRepository
                .findByIdAndPropertyIdAndBankAccountId(importBatchId, propertyId, bankAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Statement import batch not found with id: " + importBatchId));
        return toResponse(batch, List.of(), false);
    }

    @Override
    @Transactional(readOnly = true)
    public Page<FinanceBankStatementLineResponse> listStatementLines(
            UUID propertyId,
            UUID bankAccountId,
            UUID importBatchId,
            Integer page,
            Integer size
    ) {
        requireBankAccountInProperty(propertyId, bankAccountId);
        importRepository.findByIdAndPropertyIdAndBankAccountId(importBatchId, propertyId, bankAccountId)
                .orElseThrow(() -> new ResourceNotFoundException("Statement import batch not found with id: " + importBatchId));
        Pageable pageable = buildPageable(page, size);
        return lineRepository.findByImportBatchIdOrderByLineSequenceAsc(importBatchId, pageable)
                .map(this::toLineResponse);
    }

    private void requireBankAccountInProperty(UUID propertyId, UUID bankAccountId) {
        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }
        if (bankAccountRepository.findByIdAndPropertyId(bankAccountId, propertyId).isEmpty()) {
            throw new ResourceNotFoundException("Bank account not found with id: " + bankAccountId);
        }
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

    private List<FinanceBankStatementLineRequest> validateAndSortLines(FinanceBankStatementManualImportRequest request) {
        List<FinanceBankStatementLineRequest> lines = request.getLines();
        if (lines == null || lines.isEmpty()) {
            throw new BusinessValidationException("At least one statement line is required.");
        }
        if (lines.size() > MAX_STATEMENT_LINES) {
            throw new BusinessValidationException("Manual statement import cannot exceed " + MAX_STATEMENT_LINES + " lines.");
        }
        Set<Integer> sequences = new HashSet<>();
        for (FinanceBankStatementLineRequest line : lines) {
            if (line.getLineSequence() == null || line.getLineSequence() < 1) {
                throw new BusinessValidationException("Each statement line must specify lineSequence >= 1.");
            }
            if (!sequences.add(line.getLineSequence())) {
                throw new BusinessValidationException("Duplicate lineSequence: " + line.getLineSequence());
            }
            if (line.getNarration() == null || line.getNarration().trim().isEmpty()) {
                throw new BusinessValidationException("Line " + line.getLineSequence() + " narration is required.");
            }
        }
        return lines.stream()
                .sorted(Comparator.comparingInt(FinanceBankStatementLineRequest::getLineSequence))
                .toList();
    }

    private List<StatementDuplicateWarningItem> detectDuplicateWarnings(
            UUID propertyId,
            UUID bankAccountId,
            List<FinanceBankStatementLineRequest> sortedLines,
            List<String> rowFingerprints
    ) {
        List<FinanceBankStatementLine> existing = lineRepository.findSealedDuplicates(
                propertyId, bankAccountId, new HashSet<>(rowFingerprints)
        );
        if (existing.isEmpty()) {
            return List.of();
        }
        Map<String, FinanceBankStatementLine> byFp = new HashMap<>();
        for (FinanceBankStatementLine line : existing) {
            byFp.putIfAbsent(line.getRowFingerprint(), line);
        }
        List<StatementDuplicateWarningItem> warnings = new ArrayList<>();
        for (int i = 0; i < sortedLines.size(); i++) {
            FinanceBankStatementLine match = byFp.get(rowFingerprints.get(i));
            if (match != null) {
                FinanceBankStatementLineRequest submitted = sortedLines.get(i);
                warnings.add(new StatementDuplicateWarningItem(
                        submitted.getLineSequence(),
                        submitted.getTransactionDate(),
                        submitted.getDirection(),
                        scale2(submitted.getAmount()),
                        match.getImportBatchId(),
                        match.getLineSequence()
                ));
            }
        }
        return warnings;
    }

    private void appendAuditEvent(
            FinanceBankStatementImport batch,
            BigDecimal totalCredits,
            BigDecimal totalDebits,
            String actor
    ) {
        String payload = String.format(
                Locale.ROOT,
                "{\"bankAccountId\":\"%s\",\"importBatchId\":\"%s\",\"importSource\":\"%s\",\"statementFrom\":\"%s\",\"statementTo\":\"%s\",\"currency\":\"%s\",\"openingBalance\":\"%s\",\"closingBalance\":\"%s\",\"totalCredits\":\"%s\",\"totalDebits\":\"%s\",\"lineCount\":%d}",
                batch.getBankAccountId(),
                batch.getId(),
                batch.getImportSource(),
                batch.getStatementFrom(),
                batch.getStatementTo(),
                batch.getCurrency(),
                batch.getOpeningBalance().toPlainString(),
                batch.getClosingBalance().toPlainString(),
                totalCredits.toPlainString(),
                totalDebits.toPlainString(),
                batch.getLineCount()
        );
        String sql = """
                INSERT INTO finance_audit_events
                    (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by)
                VALUES
                    (:propertyId, 'BANK_STATEMENT_IMPORT_SEALED', 'BANK_STATEMENT_IMPORT', :aggregateId, CAST(:payload AS jsonb), :performedBy)
                """;
        jdbcTemplate.update(sql, new MapSqlParameterSource()
                .addValue("propertyId", batch.getPropertyId())
                .addValue("aggregateId", batch.getId())
                .addValue("payload", payload)
                .addValue("performedBy", actor));
    }

    private String computeRequestFingerprint(
            UUID propertyId,
            UUID bankAccountId,
            FinanceBankStatementManualImportRequest req,
            List<FinanceBankStatementLineRequest> sortedLines
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append(propertyId).append('|')
                .append(bankAccountId).append('|')
                .append(req.getStatementFrom()).append('|')
                .append(req.getStatementTo()).append('|')
                .append(req.getCurrency().trim().toUpperCase(Locale.ROOT)).append('|')
                .append(scale2(req.getOpeningBalance()).toPlainString()).append('|')
                .append(scale2(req.getClosingBalance()).toPlainString()).append('|')
                .append(normalizeOptional(req.getSourceFileName())).append('|')
                .append(normalizeSha256(req.getSourceFileSha256()));
        for (FinanceBankStatementLineRequest line : sortedLines) {
            LocalDate valueDate = line.getValueDate() != null ? line.getValueDate() : line.getTransactionDate();
            sb.append("|L:")
                    .append(line.getLineSequence()).append(',')
                    .append(line.getTransactionDate()).append(',')
                    .append(valueDate).append(',')
                    .append(line.getDirection()).append(',')
                    .append(scale2(line.getAmount()).toPlainString()).append(',')
                    .append(normalizeOptional(line.getBankReference())).append(',')
                    .append(line.getNarration().trim()).append(',')
                    .append(line.getRunningStatementBalance() != null
                            ? scale2(line.getRunningStatementBalance()).toPlainString()
                            : "null");
        }
        return sha256Hex(sb.toString());
    }

    private String computeRowFingerprint(
            UUID bankAccountId,
            FinanceBankStatementLineRequest line,
            BigDecimal scaledAmount
    ) {
        String normRef = line.getBankReference() == null ? "" : line.getBankReference().trim().toUpperCase(Locale.ROOT);
        String normNarration = line.getNarration().trim().replaceAll("\\s+", " ").toUpperCase(Locale.ROOT);
        String canonical = bankAccountId + "|" + line.getTransactionDate() + "|" + line.getDirection()
                + "|" + scaledAmount.toPlainString() + "|" + normRef + "|" + normNarration;
        return sha256Hex(canonical);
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

    private BigDecimal scale2(BigDecimal value) {
        if (value == null) {
            throw new BusinessValidationException("Monetary value is required.");
        }
        try {
            return ensureNumeric18_2(value.setScale(2, RoundingMode.UNNECESSARY), "Monetary value");
        } catch (ArithmeticException ex) {
            throw new BusinessValidationException("Monetary value must have at most 2 decimal places.");
        }
    }

    private BigDecimal ensureNumeric18_2(BigDecimal value, String label) {
        if (value.abs().compareTo(MAX_NUMERIC_18_2) > 0) {
            throw new BusinessValidationException(label + " exceeds NUMERIC(18,2) bounds.");
        }
        return value;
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

    private String normalizeSha256(String raw) {
        String trimmed = normalizeOptional(raw);
        return trimmed == null ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private String normalizeOptional(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String resolveActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            return "system";
        }
        return auth.getName();
    }

    private FinanceBankStatementImportResponse toResponse(
            FinanceBankStatementImport b,
            List<StatementDuplicateWarningItem> warnings,
            boolean replayed
    ) {
        FinanceBankStatementImportResponse r = new FinanceBankStatementImportResponse();
        r.setId(b.getId());
        r.setPropertyId(b.getPropertyId());
        r.setBankAccountId(b.getBankAccountId());
        r.setImportSource(b.getImportSource());
        r.setStatementFrom(b.getStatementFrom());
        r.setStatementTo(b.getStatementTo());
        r.setCurrency(b.getCurrency());
        r.setOpeningBalance(b.getOpeningBalance());
        r.setClosingBalance(b.getClosingBalance());
        r.setSourceFileName(b.getSourceFileName());
        r.setSourceFileSha256(b.getSourceFileSha256());
        r.setLineCount(b.getLineCount());
        r.setStatus(b.getStatus());
        r.setImportedBy(b.getImportedBy());
        r.setCreatedAt(b.getCreatedAt());
        r.setSealedAt(b.getSealedAt());
        r.setDuplicateWarnings(warnings);
        r.setReplayed(replayed);
        return r;
    }

    private FinanceBankStatementLineResponse toLineResponse(FinanceBankStatementLine l) {
        FinanceBankStatementLineResponse r = new FinanceBankStatementLineResponse();
        r.setId(l.getId());
        r.setPropertyId(l.getPropertyId());
        r.setBankAccountId(l.getBankAccountId());
        r.setImportBatchId(l.getImportBatchId());
        r.setLineSequence(l.getLineSequence());
        r.setTransactionDate(l.getTransactionDate());
        r.setValueDate(l.getValueDate());
        r.setDirection(l.getDirection());
        r.setAmount(l.getAmount());
        r.setBankReference(l.getBankReference());
        r.setNarration(l.getNarration());
        r.setRunningStatementBalance(l.getRunningStatementBalance());
        r.setCreatedAt(l.getCreatedAt());
        return r;
    }
}
