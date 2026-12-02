package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.GuestArCollectionCreateRequest;
import com.homestay.pms_backend.dto.response.GuestArCollectionResponse;
import com.homestay.pms_backend.entity.GuestArCollection;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.GuestFolioAuditEvent;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.FolioAuditAction;
import com.homestay.pms_backend.enums.FolioStatus;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.GuestArCollectionMapper;
import com.homestay.pms_backend.repository.GuestArCollectionRepository;
import com.homestay.pms_backend.repository.GuestFolioAuditEventRepository;
import com.homestay.pms_backend.repository.GuestFolioRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.GuestArCollectionService;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class GuestArCollectionServiceImpl implements GuestArCollectionService {

    private static final Logger log = LoggerFactory.getLogger(GuestArCollectionServiceImpl.class);

    private final GuestArCollectionRepository collectionRepository;
    private final GuestFolioRepository guestFolioRepository;
    private final PropertyRepository propertyRepository;
    private final GuestFolioAuditEventRepository auditEventRepository;
    private final GuestArCollectionMapper mapper;
    private final JdbcTemplate jdbcTemplate;
    private final IdempotencyFingerprintService fingerprintService;
    private final StaffAuthorizationService staffAuthorizationService;
    private final IdempotencyService idempotencyService;

    @Autowired
    public GuestArCollectionServiceImpl(
            GuestArCollectionRepository collectionRepository,
            GuestFolioRepository guestFolioRepository,
            PropertyRepository propertyRepository,
            GuestFolioAuditEventRepository auditEventRepository,
            GuestArCollectionMapper mapper,
            JdbcTemplate jdbcTemplate,
            IdempotencyFingerprintService fingerprintService,
            StaffAuthorizationService staffAuthorizationService,
            @Autowired(required = false) IdempotencyService idempotencyService
    ) {
        this.collectionRepository = collectionRepository;
        this.guestFolioRepository = guestFolioRepository;
        this.propertyRepository = propertyRepository;
        this.auditEventRepository = auditEventRepository;
        this.mapper = mapper;
        this.jdbcTemplate = jdbcTemplate;
        this.fingerprintService = fingerprintService;
        this.staffAuthorizationService = staffAuthorizationService;
        this.idempotencyService = idempotencyService;
    }

    @Override
    @Transactional
    public IdempotentResult<GuestArCollectionResponse> collectGuestArIdempotent(
            UUID folioId,
            String idempotencyKey,
            GuestArCollectionCreateRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required for Guest AR collections");
        }
        String cleanIdempotencyKey = idempotencyKey.trim();
        if (cleanIdempotencyKey.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters");
        }
        if (request == null) {
            throw new BusinessValidationException("Collection request payload is required");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Collection amount must be strictly greater than 0.00");
        }
        if (request.getPaymentMethod() == null) {
            throw new BusinessValidationException("Payment method is required");
        }

        BigDecimal amount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (folio.getStatus() != FolioStatus.OPEN) {
            throw new BusinessValidationException("Cannot collect Guest AR for folio with status: " + folio.getStatus());
        }

        Property property = propertyRepository.findById(folio.getPropertyId())
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + folio.getPropertyId()));

        String tz = property.getTimezone() != null && !property.getTimezone().isBlank()
                ? property.getTimezone()
                : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));
        LocalDate paymentDate = request.getPaymentDate() != null ? request.getPaymentDate() : propertyToday;

        if (paymentDate.isAfter(propertyToday)) {
            throw new BusinessValidationException(
                    "Future-dated Guest AR collections cannot be posted as received. Property current date is " + propertyToday
            );
        }
        if (paymentDate.isBefore(propertyToday)) {
            boolean canBackdate = staffAuthorizationService != null
                    && (staffAuthorizationService.isGlobalSuperAdmin()
                    || staffAuthorizationService.hasPropertyRole(property.getId(), StaffRole.PROPERTY_ADMIN));
            if (!canBackdate) {
                throw new BusinessValidationException(
                        "Receptionists are not authorized to backdate Guest AR collections. Payment date must match current property date: "
                                + propertyToday
                );
            }
        }

        LocalDate lockedUntil = jdbcTemplate.query(
                "SELECT books_locked_until_date FROM property_financial_settings WHERE property_id = ?",
                rs -> rs.next() ? rs.getObject("books_locked_until_date", LocalDate.class) : null,
                property.getId()
        );
        if (lockedUntil != null && !paymentDate.isAfter(lockedUntil)) {
            throw new BusinessValidationException(
                    "Accounting date " + paymentDate + " is in a locked accounting period (books locked until " + lockedUntil + ")"
            );
        }

        String externalRef = request.getExternalReference() != null ? request.getExternalReference().trim() : null;
        if (externalRef != null && externalRef.isEmpty()) {
            externalRef = null;
        }
        String verificationNotes = request.getVerificationNotes() != null ? request.getVerificationNotes().trim() : null;
        if (verificationNotes != null && verificationNotes.isEmpty()) {
            verificationNotes = null;
        }

        if (request.getPaymentMethod() == PaymentMethod.UPI
                || request.getPaymentMethod() == PaymentMethod.BANK_TRANSFER) {
            if (externalRef == null) {
                throw new BusinessValidationException(
                        "External transaction reference (e.g. UTR / transaction ID) is required for " + request.getPaymentMethod()
                );
            }
            if (!Boolean.TRUE.equals(request.getVerified())) {
                throw new BusinessValidationException(
                        request.getPaymentMethod() + " collections must be explicitly verified against bank credit before posting"
                );
            }
            if (verificationNotes == null) {
                throw new BusinessValidationException(
                        "Verification notes or evidence reference are required for " + request.getPaymentMethod()
                );
            }
        }

        String requestFingerprint = fingerprintService.generateGuestArCollectionFingerprint(folioId, request);

        // STEP 1: Durable Financial Idempotency Check (survives api_idempotency_keys expiry/purging)
        Optional<GuestArCollection> preLockExisting = collectionRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(),
                cleanIdempotencyKey
        );
        if (preLockExisting.isPresent()) {
            GuestArCollection existing = preLockExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for Guest AR collection idempotency key [{}]", cleanIdempotencyKey);
                throw new IdempotencyConflictException(
                        "The idempotency key is already used with a different request payload."
                );
            }
            return new IdempotentResult<>(mapResponse(existing), true, cleanIdempotencyKey);
        }

        // STEP 2: HTTP Idempotency Claim (for concurrent IN_PROGRESS detection)
        UUID principalId = idempotencyService != null
                ? idempotencyService.resolvePrincipalId()
                : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.COLLECT_GUEST_AR,
                    principalId,
                    cleanIdempotencyKey,
                    requestFingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                GuestArCollection existing = collectionRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Guest AR collection not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapResponse(existing), true, cleanIdempotencyKey);
            }
        }

        // STEP 3: Lock parent guest_folios row (same Level-1 lock order as V18 DepositApplicationServiceImpl)
        jdbcTemplate.queryForObject("SELECT id FROM guest_folios WHERE id = ? FOR UPDATE", UUID.class, folio.getId());

        // Post-lock idempotency re-check
        Optional<GuestArCollection> postLockExisting = collectionRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(),
                cleanIdempotencyKey
        );
        if (postLockExisting.isPresent()) {
            GuestArCollection existing = postLockExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                throw new IdempotencyConflictException(
                        "The idempotency key is already used with a different request payload."
                );
            }
            return new IdempotentResult<>(mapResponse(existing), true, cleanIdempotencyKey);
        }

        // Electronic reference uniqueness check
        if ((request.getPaymentMethod() == PaymentMethod.UPI || request.getPaymentMethod() == PaymentMethod.BANK_TRANSFER)
                && collectionRepository.existsPostedElectronicReference(
                property.getId(),
                request.getPaymentMethod().name(),
                externalRef
        )) {
            throw new BusinessValidationException(
                    "Duplicate external transaction reference [" + externalRef + "] for "
                            + request.getPaymentMethod() + " in this property."
            );
        }

        // Authoritative available Guest AR check under folio lock
        BigDecimal postedEarned = querySum(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_earned_accommodation_charges WHERE folio_id = ? AND status = 'POSTED'",
                folio.getId()
        );
        BigDecimal depositApplied = querySum(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_deposit_applications WHERE folio_id = ? AND status = 'POSTED'",
                folio.getId()
        );
        BigDecimal alreadyCollected = querySum(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_ar_collections WHERE folio_id = ? AND status = 'POSTED'",
                folio.getId()
        );
        BigDecimal availableGuestAr = postedEarned.subtract(depositApplied).subtract(alreadyCollected).setScale(2, RoundingMode.HALF_UP);

        if (availableGuestAr.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("No outstanding posted Guest AR is available for collection on folio " + folio.getFolioNumber());
        }
        if (amount.compareTo(availableGuestAr) > 0) {
            throw new BusinessValidationException(
                    "Collection amount (" + amount + ") exceeds available posted Guest AR (" + availableGuestAr + ") on folio "
                            + folio.getFolioNumber()
            );
        }

        UUID periodId = findOpenAccountingPeriod(property.getId(), paymentDate);
        String debitAccountCode = request.getPaymentMethod() == PaymentMethod.CASH ? "1010" : "1020";
        UUID debitAccountId = findPostingAccount(property.getId(), debitAccountCode);
        String creditAccountCode = "1100";
        UUID creditAccountId = findPostingAccount(property.getId(), creditAccountCode);

        String journalEntryNumber = "JE-" + property.getCode() + "-" + collectionRepository.getNextJournalSequenceValue();
        String collectionNumber = "COL-" + property.getCode() + "-" + collectionRepository.getNextCollectionSequenceValue();
        String actor = resolveCurrentActor();
        UUID journalEntryId = UUID.randomUUID();
        UUID collectionId = UUID.randomUUID();

        // 1. Insert V7 journal draft & 2 lines (Dr 1010/1020, Cr 1100)
        insertJournalEntryDraft(
                journalEntryId, property.getId(), periodId, journalEntryNumber,
                paymentDate, cleanIdempotencyKey, collectionId, actor, folio.getFolioNumber()
        );
        insertJournalLines(
                property.getId(), journalEntryId, debitAccountId, creditAccountId,
                amount, folio, collectionId, collectionNumber, request.getPaymentMethod()
        );

        // 2. Post V7 journal entry atomically
        executePostJournalEntry(journalEntryId, actor);

        // 3. Persist immutable GuestArCollection (verified by PostgreSQL BEFORE INSERT trigger)
        Instant now = Instant.now();
        GuestArCollection entity = new GuestArCollection();
        entity.setId(collectionId);
        entity.setPropertyId(property.getId());
        entity.setFolioId(folio.getId());
        entity.setReservationId(folio.getReservationId());
        entity.setGuestId(folio.getGuestId());
        entity.setCollectionNumber(collectionNumber);
        entity.setPaymentMethod(request.getPaymentMethod());
        entity.setPaymentDate(paymentDate);
        entity.setAmount(amount);
        entity.setCurrency("INR");
        entity.setStatus("POSTED");
        entity.setVerificationMode(
                request.getPaymentMethod() == PaymentMethod.CASH
                        ? PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED
                        : PaymentVerificationMode.MANUAL_STAFF_ATTESTATION
        );
        entity.setDebitAccountId(debitAccountId);
        entity.setCreditAccountId(creditAccountId);
        entity.setJournalEntryId(journalEntryId);
        entity.setExternalReference(externalRef);
        entity.setVerifiedAt(now);
        entity.setVerifiedBy(actor);
        entity.setVerificationNotes(verificationNotes);
        entity.setIdempotencyKey(cleanIdempotencyKey);
        entity.setRequestFingerprint(requestFingerprint);
        entity.setCollectedAt(now);
        entity.setCreatedAt(now);
        entity.setCreatedBy(actor);

        collectionRepository.saveAndFlush(entity);

        // 4. Write Folio Audit Event & Complete HTTP idempotency claim
        String auditPayload = String.format(
                "{\"collectionNumber\":\"%s\",\"amount\":%s,\"paymentMethod\":\"%s\",\"journalEntryNumber\":\"%s\",\"idempotencyKey\":\"%s\"}",
                collectionNumber, amount, request.getPaymentMethod(), journalEntryNumber, cleanIdempotencyKey
        );
        auditEventRepository.save(new GuestFolioAuditEvent(
                property.getId(), folio.getId(), actor, FolioAuditAction.GUEST_AR_COLLECTED, auditPayload
        ));

        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), entity.getId(), 201);
        }

        GuestArCollectionResponse response = mapper.toResponse(
                entity,
                debitAccountCode,
                creditAccountCode,
                journalEntryNumber
        );
        return new IdempotentResult<>(response, false, cleanIdempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<GuestArCollectionResponse> getCollectionsForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));
        return collectionRepository
                .findByPropertyIdAndFolioIdOrderByCollectedAtAscCreatedAtAsc(folio.getPropertyId(), folio.getId())
                .stream()
                .map(this::mapResponse)
                .toList();
    }

    private GuestArCollectionResponse mapResponse(GuestArCollection entity) {
        String debitCode = findAccountCode(entity.getDebitAccountId());
        String creditCode = findAccountCode(entity.getCreditAccountId());
        String journalNumber = findJournalEntryNumber(entity.getJournalEntryId());
        return mapper.toResponse(entity, debitCode, creditCode, journalNumber);
    }

    private BigDecimal querySum(String sql, UUID folioId) {
        BigDecimal val = jdbcTemplate.queryForObject(sql, BigDecimal.class, folioId);
        return val != null ? val.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
    }

    private UUID findOpenAccountingPeriod(UUID propertyId, LocalDate date) {
        String sql = """
                SELECT id FROM finance_accounting_periods
                WHERE property_id = ? AND status = 'OPEN'
                  AND ? >= start_date AND ? <= end_date
                ORDER BY period_number ASC LIMIT 1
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
                  AND is_active = TRUE AND is_allow_posting = TRUE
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

    private String findAccountCode(UUID accountId) {
        List<String> codes = jdbcTemplate.query(
                "SELECT account_code FROM finance_accounts WHERE id = ?",
                (rs, rowNum) -> rs.getString("account_code"),
                accountId
        );
        return codes.isEmpty() ? null : codes.get(0);
    }

    private String findJournalEntryNumber(UUID journalEntryId) {
        List<String> nums = jdbcTemplate.query(
                "SELECT entry_number FROM finance_journal_entries WHERE id = ?",
                (rs, rowNum) -> rs.getString("entry_number"),
                journalEntryId
        );
        return nums.isEmpty() ? null : nums.get(0);
    }

    private void insertJournalEntryDraft(
            UUID journalEntryId, UUID propertyId, UUID periodId, String entryNumber,
            LocalDate date, String idempotencyKey, UUID collectionId, String actor, String folioNumber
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
                    'INR', ?, 'AR_COLLECTION', 'GUEST_AR_COLLECTION', ?,
                    ?, 0.00, ?
                )
                """;
        String description = "Guest AR collection for Folio " + folioNumber;
        jdbcTemplate.update(
                sql,
                journalEntryId, propertyId, periodId, entryNumber,
                Date.valueOf(date), Date.valueOf(date),
                description, collectionId,
                idempotencyKey, actor
        );
    }

    private void insertJournalLines(
            UUID propertyId, UUID journalEntryId, UUID debitAccountId, UUID creditAccountId,
            BigDecimal amount, GuestFolio folio, UUID collectionId, String collectionNumber, PaymentMethod method
    ) {
        String lineSql = """
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, account_id,
                    line_number, debit_amount, credit_amount, description,
                    reservation_id, guest_id, entity_type, entity_id
                ) VALUES (
                    gen_random_uuid(), ?, ?, ?,
                    ?, ?, ?, ?,
                    ?, ?, 'GUEST_AR_COLLECTION', ?
                )
                """;

        // Line 1: Debit Cash (1010) or Bank (1020)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, debitAccountId,
                1, amount, BigDecimal.ZERO, "Guest AR collection via " + method + " (" + collectionNumber + ")",
                folio.getReservationId(), folio.getGuestId(), collectionId
        );

        // Line 2: Credit Guest Accounts Receivable (1100)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, creditAccountId,
                2, BigDecimal.ZERO, amount, "Settle Guest AR for Folio " + folio.getFolioNumber(),
                folio.getReservationId(), folio.getGuestId(), collectionId
        );
    }

    private void executePostJournalEntry(UUID journalEntryId, String actor) {
        jdbcTemplate.execute((Connection conn) -> {
            try (PreparedStatement ps = conn.prepareStatement("SELECT fn_post_journal_entry(?, ?)")) {
                ps.setObject(1, journalEntryId);
                ps.setString(2, actor);
                ps.execute();
            }
            return null;
        });
    }

    private String resolveCurrentActor() {
        return staffAuthorizationService.getCurrentPrincipal()
                .map(p -> p.staffUserId() != null ? p.staffUserId().toString() : p.email())
                .orElse("SYSTEM");
    }
}
