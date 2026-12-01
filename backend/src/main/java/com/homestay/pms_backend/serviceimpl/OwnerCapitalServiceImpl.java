package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.OwnerCapitalContributionRequest;
import com.homestay.pms_backend.dto.request.PropertyOwnerCreateRequest;
import com.homestay.pms_backend.dto.response.OwnerCapitalContributionResponse;
import com.homestay.pms_backend.dto.response.PropertyOwnerResponse;
import com.homestay.pms_backend.entity.OwnerCapitalContribution;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.PropertyOwner;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.OwnerContributionMethod;
import com.homestay.pms_backend.enums.OwnerContributionStatus;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.OwnerCapitalMapper;
import com.homestay.pms_backend.repository.OwnerCapitalContributionRepository;
import com.homestay.pms_backend.repository.PropertyOwnerRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
import com.homestay.pms_backend.service.OwnerCapitalService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

@Service
public class OwnerCapitalServiceImpl implements OwnerCapitalService {

    private static final Logger log = LoggerFactory.getLogger(OwnerCapitalServiceImpl.class);

    public static final String CASH_ACCOUNT_CODE = "1010";
    public static final String BANK_ACCOUNT_CODE = "1020";
    public static final String OWNERS_CAPITAL_ACCOUNT_CODE = "3010";
    public static final String JOURNAL_SOURCE_TYPE = "OWNER_CAPITAL_CONTRIBUTION";

    private final PropertyOwnerRepository ownerRepository;
    private final OwnerCapitalContributionRepository contributionRepository;
    private final PropertyRepository propertyRepository;
    private final JdbcTemplate jdbcTemplate;
    private final StaffAuthorizationService staffAuthorizationService;
    private final IdempotencyFingerprintService fingerprintService;
    private final OwnerCapitalMapper ownerCapitalMapper;
    private final IdempotencyService idempotencyService;

    @Autowired
    public OwnerCapitalServiceImpl(
            PropertyOwnerRepository ownerRepository,
            OwnerCapitalContributionRepository contributionRepository,
            PropertyRepository propertyRepository,
            JdbcTemplate jdbcTemplate,
            StaffAuthorizationService staffAuthorizationService,
            IdempotencyFingerprintService fingerprintService,
            OwnerCapitalMapper ownerCapitalMapper,
            @Autowired(required = false) IdempotencyService idempotencyService
    ) {
        this.ownerRepository = ownerRepository;
        this.contributionRepository = contributionRepository;
        this.propertyRepository = propertyRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.staffAuthorizationService = staffAuthorizationService;
        this.fingerprintService = fingerprintService;
        this.ownerCapitalMapper = ownerCapitalMapper;
        this.idempotencyService = idempotencyService;
    }

    @Override
    @Transactional
    public PropertyOwnerResponse registerOwner(UUID propertyId, PropertyOwnerCreateRequest request) {
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        if (request == null || request.getOwnerName() == null || request.getOwnerName().trim().isEmpty()) {
            throw new BusinessValidationException("Owner display name is required");
        }
        String cleanName = request.getOwnerName().trim();
        if (cleanName.length() > 150) {
            throw new BusinessValidationException("Owner display name must not exceed 150 characters");
        }

        String actor = resolveCurrentActor();
        Instant now = Instant.now();

        PropertyOwner owner = new PropertyOwner();
        owner.setId(UUID.randomUUID());
        owner.setPropertyId(property.getId());
        owner.setOwnerName(cleanName);
        owner.setContactEmail(trimToNull(request.getContactEmail(), 150));
        owner.setContactPhone(trimToNull(request.getContactPhone(), 32));
        owner.setActive(true);
        owner.setCreatedAt(now);
        owner.setCreatedBy(actor);
        owner.setUpdatedAt(now);
        owner.setUpdatedBy(actor);

        PropertyOwner saved = ownerRepository.saveAndFlush(owner);

        String auditPayload = String.format(
                "{\"ownerId\":\"%s\",\"ownerName\":\"%s\",\"active\":true}",
                saved.getId(), escapeJson(saved.getOwnerName())
        );
        insertFinanceAuditEvent(property.getId(), "PROPERTY_OWNER_REGISTERED", "PROPERTY_OWNER", saved.getId(), auditPayload, actor);

        return ownerCapitalMapper.toOwnerResponse(saved, BigDecimal.ZERO);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PropertyOwnerResponse> getOwnersForProperty(UUID propertyId) {
        propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        List<PropertyOwner> owners = ownerRepository.findByPropertyIdOrderByOwnerNameAsc(propertyId);
        Map<UUID, BigDecimal> totalsByOwner = loadContributedTotalsByOwner(propertyId);

        List<PropertyOwnerResponse> responses = new ArrayList<>(owners.size());
        for (PropertyOwner owner : owners) {
            responses.add(ownerCapitalMapper.toOwnerResponse(owner, totalsByOwner.getOrDefault(owner.getId(), BigDecimal.ZERO)));
        }
        return responses;
    }

    @Override
    @Transactional
    public OwnerCapitalContributionResponse recordContribution(
            UUID propertyId,
            String idempotencyKey,
            OwnerCapitalContributionRequest request
    ) {
        return recordContributionIdempotent(propertyId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<OwnerCapitalContributionResponse> recordContributionIdempotent(
            UUID propertyId,
            String idempotencyKey,
            OwnerCapitalContributionRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required for owner capital contributions");
        }
        String cleanIdempotencyKey = idempotencyKey.trim();
        if (cleanIdempotencyKey.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters");
        }

        if (request == null) {
            throw new BusinessValidationException("Owner capital contribution request payload is required");
        }
        if (request.getOwnerId() == null) {
            throw new BusinessValidationException("Owner ID is required");
        }
        if (request.getContributionMethod() == null) {
            throw new BusinessValidationException("Contribution method is required (CASH_CONTRIBUTION or BANK_CONTRIBUTION)");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Contribution amount must be strictly greater than 0.00");
        }
        BigDecimal amount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        String currency = request.getCurrency() != null && !request.getCurrency().trim().isEmpty()
                ? request.getCurrency().trim().toUpperCase()
                : "INR";
        if (!"INR".equals(currency)) {
            throw new BusinessValidationException("Unsupported currency '" + currency + "'. Only INR is supported.");
        }

        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        String tz = property.getTimezone() != null && !property.getTimezone().isBlank() ? property.getTimezone() : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));
        LocalDate transactionDate = request.getTransactionDate() != null ? request.getTransactionDate() : propertyToday;
        LocalDate accountingDate = request.getAccountingDate() != null ? request.getAccountingDate() : propertyToday;

        if (transactionDate.isAfter(propertyToday) || accountingDate.isAfter(propertyToday)) {
            throw new BusinessValidationException("Future-dated owner capital contributions cannot be posted. Property current date is " + propertyToday);
        }

        boolean isSuperAdmin = staffAuthorizationService != null && staffAuthorizationService.isGlobalSuperAdmin();
        if ((transactionDate.isBefore(propertyToday) || accountingDate.isBefore(propertyToday)) && !isSuperAdmin) {
            throw new BusinessValidationException("Property staff cannot backdate owner capital contributions. Date must match property current date: " + propertyToday);
        }

        // Verification evidence contract
        String externalRef = trimToNull(request.getExternalReference(), 128);
        String verificationNotes = trimToNull(request.getVerificationNotes(), 500);
        PaymentVerificationMode verificationMode;

        if (request.getContributionMethod() == OwnerContributionMethod.CASH_CONTRIBUTION) {
            if (!Boolean.TRUE.equals(request.getCashReceivedAcknowledged())) {
                throw new BusinessValidationException("Physical cash receipt acknowledgement is required for CASH_CONTRIBUTION");
            }
            if (verificationNotes == null) {
                throw new BusinessValidationException("Verification notes documenting physical cash receipt are required for CASH_CONTRIBUTION");
            }
            if (externalRef == null) {
                externalRef = "CASH";
            }
            verificationMode = PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED;
        } else if (request.getContributionMethod() == OwnerContributionMethod.BANK_CONTRIBUTION) {
            if (externalRef == null) {
                throw new BusinessValidationException("External bank transaction reference (e.g. UTR / NEFT / IMPS ID) is required for BANK_CONTRIBUTION");
            }
            if (!Boolean.TRUE.equals(request.getBankCreditVerified())) {
                throw new BusinessValidationException("Manual bank-credit verification confirmation is required for BANK_CONTRIBUTION");
            }
            if (verificationNotes == null) {
                throw new BusinessValidationException("Manual bank-credit verification evidence notes are required for BANK_CONTRIBUTION");
            }
            verificationMode = PaymentVerificationMode.MANUAL_STAFF_ATTESTATION;
        } else {
            throw new BusinessValidationException("Unsupported contribution method: " + request.getContributionMethod());
        }

        String requestFingerprint = fingerprintService.generateOwnerCapitalFingerprint(property.getId(), request);

        // STEP 1: Durable Financial Idempotency Check (survives V13 api_idempotency_keys cleanup)
        Optional<OwnerCapitalContribution> durableExisting = contributionRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanIdempotencyKey
        );
        if (durableExisting.isPresent()) {
            OwnerCapitalContribution existing = durableExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for owner capital idempotency key [{}]: expected [{}], got [{}]",
                        cleanIdempotencyKey, existing.getRequestFingerprint(), requestFingerprint);
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            log.info("Replaying existing owner capital contribution [{}] for key [{}]", existing.getContributionNumber(), cleanIdempotencyKey);
            return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
        }

        // STEP 2: HTTP Idempotency Claim (concurrent IN_PROGRESS detection)
        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.POST_OWNER_CAPITAL_CONTRIBUTION,
                    principalId,
                    cleanIdempotencyKey,
                    requestFingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                OwnerCapitalContribution existing = contributionRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Owner capital contribution not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
            }
        }

        // STEP 3: Validate & Lock Property Owner
        PropertyOwner owner = ownerRepository.findById(request.getOwnerId())
                .orElseThrow(() -> new ResourceNotFoundException("Property owner not found with id: " + request.getOwnerId()));

        if (!owner.getPropertyId().equals(property.getId())) {
            throw new BusinessValidationException("Owner does not belong to the target property");
        }
        if (!owner.isActive()) {
            throw new BusinessValidationException("Cannot record capital contribution for inactive owner: " + owner.getOwnerName());
        }

        jdbcTemplate.queryForObject("SELECT id FROM property_owners WHERE id = ? FOR UPDATE", UUID.class, owner.getId());

        // Double-check durable idempotency post-lock
        Optional<OwnerCapitalContribution> postLockExisting = contributionRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanIdempotencyKey
        );
        if (postLockExisting.isPresent()) {
            OwnerCapitalContribution existing = postLockExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
        }

        // Duplicate bank-credit reference check (same property, different idempotency key)
        if (request.getContributionMethod() == OwnerContributionMethod.BANK_CONTRIBUTION) {
            Integer duplicateBankRefCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM owner_capital_contributions WHERE property_id = ? AND contribution_method = 'BANK_CONTRIBUTION' AND status = 'POSTED' AND LOWER(TRIM(external_reference)) = LOWER(TRIM(?))",
                    Integer.class,
                    property.getId(),
                    externalRef
            );
            if (duplicateBankRefCount != null && duplicateBankRefCount > 0) {
                throw new BusinessValidationException("A posted bank capital contribution with external reference '" + externalRef + "' already exists for this property");
            }
        }

        // STEP 4: Accounting Period & Lock Date Validation
        LocalDate lockedUntil = jdbcTemplate.query(
                "SELECT books_locked_until_date FROM property_financial_settings WHERE property_id = ?",
                rs -> rs.next() ? rs.getObject("books_locked_until_date", LocalDate.class) : null,
                property.getId()
        );
        if (lockedUntil != null && !accountingDate.isAfter(lockedUntil)) {
            throw new BusinessValidationException("Accounting date " + accountingDate
                    + " is in a locked accounting period (books locked until " + lockedUntil + ")");
        }

        UUID periodId = findOpenAccountingPeriod(property.getId(), accountingDate);

        // STEP 5: Server-side Account Resolution (never client-controlled)
        String debitAccountCode = request.getContributionMethod() == OwnerContributionMethod.CASH_CONTRIBUTION
                ? CASH_ACCOUNT_CODE
                : BANK_ACCOUNT_CODE;
        UUID debitAccountId = findPostingAccount(property.getId(), debitAccountCode);
        UUID creditAccountId = findPostingAccount(property.getId(), OWNERS_CAPITAL_ACCOUNT_CODE);

        String actor = resolveCurrentActor();
        UUID contributionId = UUID.randomUUID();
        UUID journalEntryId = UUID.randomUUID();

        Long nextContribSeq = contributionRepository.getNextContributionSequenceValue();
        String contributionNumber = "CAP-" + property.getCode() + "-" + nextContribSeq;

        Long nextJournalSeq = contributionRepository.getNextJournalSequenceValue();
        String journalEntryNumber = "JE-" + property.getCode() + "-" + nextJournalSeq;

        // STEP 6: Atomic V7 Journal Entry Draft, Lines, and Posting
        insertJournalEntryDraft(
                journalEntryId, property.getId(), periodId, journalEntryNumber,
                transactionDate, accountingDate, currency, cleanIdempotencyKey,
                contributionId, contributionNumber, owner.getOwnerName(), actor
        );

        insertJournalLines(
                property.getId(), journalEntryId, debitAccountId, creditAccountId,
                amount, contributionNumber, owner
        );

        executePostJournalEntry(journalEntryId, actor);

        // STEP 7: Persist Immutable Owner Capital Contribution
        Instant now = Instant.now();
        OwnerCapitalContribution contribution = new OwnerCapitalContribution();
        contribution.setId(contributionId);
        contribution.setPropertyId(property.getId());
        contribution.setOwnerId(owner.getId());
        contribution.setContributionNumber(contributionNumber);
        contribution.setContributionMethod(request.getContributionMethod());
        contribution.setAmount(amount);
        contribution.setCurrency(currency);
        contribution.setTransactionDate(transactionDate);
        contribution.setAccountingDate(accountingDate);
        contribution.setStatus(OwnerContributionStatus.POSTED);
        contribution.setVerificationMode(verificationMode);
        contribution.setExternalReference(externalRef);
        contribution.setVerifiedAt(now);
        contribution.setVerifiedBy(actor);
        contribution.setVerificationNotes(verificationNotes);
        contribution.setDebitAccountId(debitAccountId);
        contribution.setCreditAccountId(creditAccountId);
        contribution.setJournalEntryId(journalEntryId);
        contribution.setIdempotencyKey(cleanIdempotencyKey);
        contribution.setRequestFingerprint(requestFingerprint);
        contribution.setPostedAt(now);
        contribution.setCreatedAt(now);
        contribution.setCreatedBy(actor);

        OwnerCapitalContribution saved;
        try {
            saved = contributionRepository.saveAndFlush(contribution);
        } catch (DataIntegrityViolationException dive) {
            Optional<OwnerCapitalContribution> concurrentOpt = contributionRepository.findByPropertyIdAndIdempotencyKey(
                    property.getId(), cleanIdempotencyKey
            );
            if (concurrentOpt.isPresent()) {
                OwnerCapitalContribution winner = concurrentOpt.get();
                if (!winner.getRequestFingerprint().equals(requestFingerprint)) {
                    throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
                }
                return new IdempotentResult<>(mapToResponse(winner), true, cleanIdempotencyKey);
            }
            if (request.getContributionMethod() == OwnerContributionMethod.BANK_CONTRIBUTION) {
                Integer duplicateBankRefCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM owner_capital_contributions WHERE property_id = ? AND contribution_method = 'BANK_CONTRIBUTION' AND status = 'POSTED' AND LOWER(TRIM(external_reference)) = LOWER(TRIM(?))",
                        Integer.class,
                        property.getId(),
                        externalRef
                );
                if (duplicateBankRefCount != null && duplicateBankRefCount > 0) {
                    throw new BusinessValidationException("A posted bank capital contribution with external reference '" + externalRef + "' already exists for this property");
                }
            }
            throw dive;
        }

        // STEP 8: Emit Finance Audit Event
        String auditPayload = String.format(
                "{\"contributionNumber\":\"%s\",\"ownerId\":\"%s\",\"ownerName\":\"%s\",\"method\":\"%s\",\"amount\":%s,\"journalEntryNumber\":\"%s\",\"verificationMode\":\"%s\",\"idempotencyKey\":\"%s\"}",
                contributionNumber, owner.getId(), escapeJson(owner.getOwnerName()),
                request.getContributionMethod(), amount, journalEntryNumber, verificationMode, escapeJson(cleanIdempotencyKey)
        );
        insertFinanceAuditEvent(property.getId(), "OWNER_CAPITAL_POSTED", "OWNER_CAPITAL_CONTRIBUTION", saved.getId(), auditPayload, actor);

        // STEP 9: Complete HTTP Idempotency Claim
        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), saved.getId(), 201);
        }

        return new IdempotentResult<>(mapToResponse(saved), false, cleanIdempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<OwnerCapitalContributionResponse> getContributionsForProperty(UUID propertyId, UUID ownerId) {
        propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        List<OwnerCapitalContribution> contributions;
        if (ownerId != null) {
            PropertyOwner owner = ownerRepository.findById(ownerId)
                    .orElseThrow(() -> new ResourceNotFoundException("Property owner not found with id: " + ownerId));
            if (!owner.getPropertyId().equals(propertyId)) {
                throw new BusinessValidationException("Owner does not belong to the target property");
            }
            contributions = contributionRepository.findByPropertyIdAndOwnerIdOrderByAccountingDateAscPostedAtAsc(propertyId, ownerId);
        } else {
            contributions = contributionRepository.findByPropertyIdOrderByAccountingDateAscPostedAtAsc(propertyId);
        }

        List<OwnerCapitalContributionResponse> responses = new ArrayList<>(contributions.size());
        for (OwnerCapitalContribution c : contributions) {
            responses.add(mapToResponse(c));
        }
        return responses;
    }

    private OwnerCapitalContributionResponse mapToResponse(OwnerCapitalContribution c) {
        String ownerName = ownerRepository.findById(c.getOwnerId())
                .map(PropertyOwner::getOwnerName)
                .orElse("UNKNOWN");
        String debitCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, c.getDebitAccountId()
        );
        String creditCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, c.getCreditAccountId()
        );
        String journalNumber = jdbcTemplate.queryForObject(
                "SELECT entry_number FROM finance_journal_entries WHERE id = ?", String.class, c.getJournalEntryId()
        );
        return ownerCapitalMapper.toContributionResponse(c, ownerName, debitCode, creditCode, journalNumber);
    }

    private Map<UUID, BigDecimal> loadContributedTotalsByOwner(UUID propertyId) {
        Map<UUID, BigDecimal> totals = new HashMap<>();
        jdbcTemplate.query(
                "SELECT owner_id, COALESCE(SUM(amount), 0.00) AS total FROM owner_capital_contributions WHERE property_id = ? AND status = 'POSTED' GROUP BY owner_id",
                rs -> {
                    totals.put(rs.getObject("owner_id", UUID.class), rs.getBigDecimal("total"));
                },
                propertyId
        );
        return totals;
    }

    private UUID findOpenAccountingPeriod(UUID propertyId, LocalDate date) {
        String sql = """
                SELECT id FROM finance_accounting_periods
                WHERE property_id = ? AND status = 'OPEN'
                  AND ? >= start_date AND ? <= end_date
                ORDER BY period_number ASC LIMIT 1;
                """;
        List<UUID> periods = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                propertyId, Date.valueOf(date), Date.valueOf(date)
        );
        if (periods.isEmpty()) {
            throw new BusinessValidationException("No OPEN accounting period found for property " + propertyId + " on " + date);
        }
        return periods.get(0);
    }

    private UUID findPostingAccount(UUID propertyId, String accountCode) {
        String sql = """
                SELECT id FROM finance_accounts
                WHERE property_id = ? AND account_code = ?
                  AND is_active = TRUE AND is_allow_posting = TRUE;
                """;
        List<UUID> accounts = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                propertyId, accountCode
        );
        if (accounts.isEmpty()) {
            throw new BusinessValidationException("Active posting account " + accountCode + " not found for property " + propertyId);
        }
        return accounts.get(0);
    }

    private void insertJournalEntryDraft(
            UUID journalEntryId, UUID propertyId, UUID periodId, String entryNumber,
            LocalDate transactionDate, LocalDate accountingDate, String currency,
            String idempotencyKey, UUID contributionId, String contributionNumber,
            String ownerName, String actor
    ) {
        String sql = """
                INSERT INTO finance_journal_entries (
                    id, property_id, accounting_period_id, entry_number,
                    transaction_date, accounting_date, entry_type, status,
                    currency, description, reference, source_type, source_id,
                    idempotency_key, total_amount, created_by
                ) VALUES (
                    ?, ?, ?, ?,
                    ?, ?, 'STANDARD', 'DRAFT',
                    ?, ?, ?, ?, ?,
                    ?, 0.00, ?
                );
                """;
        String description = "Owner Capital Contribution - " + ownerName + " (" + contributionNumber + ")";
        jdbcTemplate.update(
                sql,
                journalEntryId, propertyId, periodId, entryNumber,
                Date.valueOf(transactionDate), Date.valueOf(accountingDate),
                currency, description, contributionNumber, JOURNAL_SOURCE_TYPE, contributionId,
                idempotencyKey, actor
        );
    }

    private void insertJournalLines(
            UUID propertyId, UUID journalEntryId, UUID debitAccountId, UUID creditAccountId,
            BigDecimal amount, String contributionNumber, PropertyOwner owner
    ) {
        String lineSql = """
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, account_id,
                    line_number, debit_amount, credit_amount, description,
                    reservation_id, guest_id, entity_type, entity_id
                ) VALUES (
                    gen_random_uuid(), ?, ?, ?,
                    ?, ?, ?, ?,
                    NULL, NULL, 'PROPERTY_OWNER', ?
                );
                """;

        // Line 1: Debit Cash (1010) or Operating Bank (1020)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, debitAccountId,
                1, amount, BigDecimal.ZERO, "Owner Capital Deposit - " + contributionNumber,
                owner.getId()
        );

        // Line 2: Credit Owners Capital (3010)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, creditAccountId,
                2, BigDecimal.ZERO, amount, "Owners Capital Credit - " + owner.getOwnerName(),
                owner.getId()
        );
    }

    private void executePostJournalEntry(UUID journalEntryId, String actor) {
        jdbcTemplate.execute((java.sql.Connection conn) -> {
            try (java.sql.PreparedStatement ps = conn.prepareStatement("SELECT fn_post_journal_entry(?, ?)")) {
                ps.setObject(1, journalEntryId);
                ps.setString(2, actor);
                ps.execute();
            }
            return null;
        });
    }

    private void insertFinanceAuditEvent(
            UUID propertyId, String eventType, String aggregateType,
            UUID aggregateId, String payload, String performedBy
    ) {
        jdbcTemplate.update(
                "INSERT INTO finance_audit_events (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by) VALUES (?, ?, ?, ?, ?::jsonb, ?)",
                propertyId, eventType, aggregateType, aggregateId, payload, performedBy
        );
    }

    private String resolveCurrentActor() {
        return staffAuthorizationService.getCurrentPrincipal()
                .map(p -> p.staffUserId() != null ? p.staffUserId().toString() : p.email())
                .orElse("SYSTEM");
    }

    private String trimToNull(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        if (trimmed.length() > maxLength) {
            throw new BusinessValidationException("Field exceeds maximum length of " + maxLength + " characters");
        }
        return trimmed;
    }

    private String escapeJson(String input) {
        return input == null ? "" : input.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
