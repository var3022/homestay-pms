package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.DepositApplicationRequest;
import com.homestay.pms_backend.dto.response.DepositApplicationResponse;
import com.homestay.pms_backend.entity.GuestAdvanceReceipt;
import com.homestay.pms_backend.entity.GuestDepositApplication;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.GuestFolioAuditEvent;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.AdvanceReceiptStatus;
import com.homestay.pms_backend.enums.DepositApplicationStatus;
import com.homestay.pms_backend.enums.FolioAuditAction;
import com.homestay.pms_backend.enums.FolioStatus;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.DepositApplicationMapper;
import com.homestay.pms_backend.repository.GuestAdvanceReceiptRepository;
import com.homestay.pms_backend.repository.GuestDepositApplicationRepository;
import com.homestay.pms_backend.repository.GuestFolioAuditEventRepository;
import com.homestay.pms_backend.repository.GuestFolioRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.DepositApplicationService;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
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
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class DepositApplicationServiceImpl implements DepositApplicationService {

    private static final Logger log = LoggerFactory.getLogger(DepositApplicationServiceImpl.class);

    public static final String DEBIT_ACCOUNT_CODE = "2100";  // Advance Guest Deposits Liability
    public static final String CREDIT_ACCOUNT_CODE = "1100"; // Guest Ledger / Accounts Receivable

    private final GuestDepositApplicationRepository depositAppRepository;
    private final GuestAdvanceReceiptRepository advanceReceiptRepository;
    private final GuestFolioRepository guestFolioRepository;
    private final GuestFolioAuditEventRepository folioAuditEventRepository;
    private final PropertyRepository propertyRepository;
    private final JdbcTemplate jdbcTemplate;
    private final StaffAuthorizationService staffAuthorizationService;
    private final IdempotencyFingerprintService fingerprintService;
    private final DepositApplicationMapper depositAppMapper;
    private final IdempotencyService idempotencyService;

    @Autowired
    public DepositApplicationServiceImpl(
            GuestDepositApplicationRepository depositAppRepository,
            GuestAdvanceReceiptRepository advanceReceiptRepository,
            GuestFolioRepository guestFolioRepository,
            GuestFolioAuditEventRepository folioAuditEventRepository,
            PropertyRepository propertyRepository,
            JdbcTemplate jdbcTemplate,
            StaffAuthorizationService staffAuthorizationService,
            IdempotencyFingerprintService fingerprintService,
            DepositApplicationMapper depositAppMapper,
            @Autowired(required = false) IdempotencyService idempotencyService
    ) {
        this.depositAppRepository = depositAppRepository;
        this.advanceReceiptRepository = advanceReceiptRepository;
        this.guestFolioRepository = guestFolioRepository;
        this.folioAuditEventRepository = folioAuditEventRepository;
        this.propertyRepository = propertyRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.staffAuthorizationService = staffAuthorizationService;
        this.fingerprintService = fingerprintService;
        this.depositAppMapper = depositAppMapper;
        this.idempotencyService = idempotencyService;
    }

    @Override
    @Transactional
    public DepositApplicationResponse applyDeposit(UUID folioId, String idempotencyKey, DepositApplicationRequest request) {
        return applyDepositIdempotent(folioId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<DepositApplicationResponse> applyDepositIdempotent(
            UUID folioId, String idempotencyKey, DepositApplicationRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required for applying guest advance deposits");
        }
        String cleanIdempotencyKey = idempotencyKey.trim();
        if (cleanIdempotencyKey.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters");
        }

        if (request == null) {
            throw new BusinessValidationException("Deposit application request payload is required");
        }
        if (request.getAdvanceReceiptId() == null) {
            throw new BusinessValidationException("Advance receipt ID is required");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Application amount must be strictly greater than 0.00");
        }
        BigDecimal requestedAmount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (folio.getStatus() != FolioStatus.OPEN) {
            throw new BusinessValidationException("Cannot apply deposit to folio with status: " + folio.getStatus());
        }

        Property property = propertyRepository.findById(folio.getPropertyId())
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + folio.getPropertyId()));

        String tz = property.getTimezone() != null ? property.getTimezone() : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));

        String requestFingerprint = fingerprintService.generateDepositApplicationFingerprint(folioId, request);

        // STEP 1: Durable Financial Idempotency Check (survives api_idempotency_keys expiry/purging)
        Optional<GuestDepositApplication> durableExisting = depositAppRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanIdempotencyKey
        );
        if (durableExisting.isPresent()) {
            GuestDepositApplication existing = durableExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for deposit application idempotency key [{}]: expected [{}], got [{}]",
                        cleanIdempotencyKey, existing.getRequestFingerprint(), requestFingerprint);
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            log.info("Replaying existing deposit application from durable record for key [{}]", cleanIdempotencyKey);
            return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
        }

        // STEP 2: HTTP Idempotency Claim (for concurrent IN_PROGRESS detection)
        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.APPLY_ADVANCE_DEPOSIT,
                    principalId,
                    cleanIdempotencyKey,
                    requestFingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                GuestDepositApplication existing = depositAppRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Deposit application not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
            }
        }

        // 3. PESSIMISTIC CONCURRENCY CONTROL:
        // Lock folio row first (Level 1 application lock)
        jdbcTemplate.queryForObject("SELECT id FROM guest_folios WHERE id = ? FOR UPDATE", UUID.class, folio.getId());

        // Lock advance receipt row (Level 2 application lock)
        GuestAdvanceReceipt receipt = advanceReceiptRepository.findById(request.getAdvanceReceiptId())
                .orElseThrow(() -> new ResourceNotFoundException("Advance receipt not found with id: " + request.getAdvanceReceiptId()));

        jdbcTemplate.queryForObject("SELECT id FROM guest_advance_receipts WHERE id = ? FOR UPDATE", UUID.class, receipt.getId());

        // Double check post-lock idempotency
        Optional<GuestDepositApplication> postLockExisting = depositAppRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanIdempotencyKey
        );
        if (postLockExisting.isPresent()) {
            GuestDepositApplication existing = postLockExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for deposit application idempotency key [{}] after lock: expected [{}], got [{}]",
                        cleanIdempotencyKey, existing.getRequestFingerprint(), requestFingerprint);
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            log.info("Replaying existing deposit application after lock acquisition for key [{}]", cleanIdempotencyKey);
            return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
        }

        // 4. CROSS-ENTITY AND STATUS VALIDATION:
        if (!receipt.getPropertyId().equals(folio.getPropertyId())) {
            throw new BusinessValidationException("Advance receipt belongs to a different property");
        }
        if (!receipt.getFolioId().equals(folio.getId())) {
            throw new BusinessValidationException("Advance receipt belongs to a different folio");
        }
        if (!receipt.getReservationId().equals(folio.getReservationId())) {
            throw new BusinessValidationException("Advance receipt belongs to a different reservation");
        }
        if (!receipt.getGuestId().equals(folio.getGuestId())) {
            throw new BusinessValidationException("Advance receipt belongs to a different guest");
        }
        if (receipt.getStatus() != AdvanceReceiptStatus.POSTED) {
            throw new BusinessValidationException("Cannot apply deposit from advance receipt with status: " + receipt.getStatus() + ". Receipt must be POSTED.");
        }

        // 5. RECEIPT-LEVEL UNAPPLIED BALANCE VERIFICATION:
        BigDecimal alreadyAppliedOnReceipt = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_deposit_applications WHERE advance_receipt_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                receipt.getId()
        );
        if (alreadyAppliedOnReceipt == null) {
            alreadyAppliedOnReceipt = BigDecimal.ZERO;
        }
        BigDecimal availableOnReceipt = receipt.getAmount().subtract(alreadyAppliedOnReceipt).setScale(2, RoundingMode.HALF_UP);

        if (requestedAmount.compareTo(availableOnReceipt) > 0) {
            throw new BusinessValidationException("Requested application amount (" + requestedAmount
                    + ") exceeds available unapplied balance on receipt " + receipt.getReceiptNumber() + " (" + availableOnReceipt + ")");
        }

        // 6. FOLIO-LEVEL REMAINING ELIGIBLE GUEST AR VERIFICATION:
        BigDecimal totalEarnedCharges = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_earned_accommodation_charges WHERE folio_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                folio.getId()
        );
        if (totalEarnedCharges == null) {
            totalEarnedCharges = BigDecimal.ZERO;
        }

        BigDecimal totalAppliedOnFolio = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_deposit_applications WHERE folio_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                folio.getId()
        );
        if (totalAppliedOnFolio == null) {
            totalAppliedOnFolio = BigDecimal.ZERO;
        }

        BigDecimal totalCollectedOnFolio = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_ar_collections WHERE folio_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                folio.getId()
        );
        if (totalCollectedOnFolio == null) {
            totalCollectedOnFolio = BigDecimal.ZERO;
        }

        BigDecimal remainingEligibleAR = totalEarnedCharges
                .subtract(totalAppliedOnFolio)
                .subtract(totalCollectedOnFolio)
                .setScale(2, RoundingMode.HALF_UP);

        if (remainingEligibleAR.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Folio " + folio.getFolioNumber()
                    + " has no outstanding earned accommodation charges to apply deposits against");
        }

        if (requestedAmount.compareTo(remainingEligibleAR) > 0) {
            throw new BusinessValidationException("Requested application amount (" + requestedAmount
                    + ") exceeds remaining eligible Guest AR on folio " + folio.getFolioNumber() + " (" + remainingEligibleAR + ")");
        }

        // 7. ACCOUNTING PERIOD & DATE VALIDATION:
        LocalDate lockedUntil = jdbcTemplate.queryForObject(
                "SELECT books_locked_until_date FROM property_financial_settings WHERE property_id = ?",
                LocalDate.class,
                property.getId()
        );
        if (lockedUntil != null && !propertyToday.isAfter(lockedUntil)) {
            throw new BusinessValidationException("Accounting date " + propertyToday
                    + " is in a locked accounting period (books locked until " + lockedUntil + ")");
        }

        UUID periodId = findOpenAccountingPeriod(property.getId(), propertyToday);
        UUID debitAccountId = findPostingAccount(property.getId(), DEBIT_ACCOUNT_CODE);   // 2100
        UUID creditAccountId = findPostingAccount(property.getId(), CREDIT_ACCOUNT_CODE); // 1100
        String actor = resolveCurrentActor();

        UUID applicationId = UUID.randomUUID();
        UUID journalEntryId = UUID.randomUUID();

        Long nextAppSeq = depositAppRepository.getNextApplicationSequenceValue();
        String applicationNumber = "APP-" + property.getCode() + "-" + nextAppSeq;

        Long nextJournalSeq = depositAppRepository.getNextJournalSequenceValue();
        String journalEntryNumber = "JE-" + property.getCode() + "-" + nextJournalSeq;

        // 8. ATOMIC JOURNAL POSTING:
        insertJournalEntryDraft(
                journalEntryId, property.getId(), periodId, journalEntryNumber,
                propertyToday, cleanIdempotencyKey, applicationId, actor,
                folio.getFolioNumber(), receipt.getReceiptNumber()
        );

        insertJournalLines(
                property.getId(), journalEntryId, debitAccountId, creditAccountId,
                requestedAmount, folio, receipt
        );

        executePostJournalEntry(journalEntryId, actor);

        // 9. INSERT DEPOSIT APPLICATION RECORD:
        GuestDepositApplication depositApp = new GuestDepositApplication();
        depositApp.setId(applicationId);
        depositApp.setPropertyId(property.getId());
        depositApp.setFolioId(folio.getId());
        depositApp.setReservationId(folio.getReservationId());
        depositApp.setGuestId(folio.getGuestId());
        depositApp.setAdvanceReceiptId(receipt.getId());
        depositApp.setApplicationNumber(applicationNumber);
        depositApp.setAmount(requestedAmount);
        depositApp.setCurrency("INR");
        depositApp.setStatus(DepositApplicationStatus.POSTED);
        depositApp.setDebitAccountId(debitAccountId);
        depositApp.setCreditAccountId(creditAccountId);
        depositApp.setJournalEntryId(journalEntryId);
        depositApp.setIdempotencyKey(cleanIdempotencyKey);
        depositApp.setRequestFingerprint(requestFingerprint);
        depositApp.setAppliedAt(Instant.now());
        depositApp.setCreatedAt(Instant.now());
        depositApp.setCreatedBy(actor);

        GuestDepositApplication savedApp;
        try {
            savedApp = depositAppRepository.saveAndFlush(depositApp);
        } catch (DataIntegrityViolationException ex) {
            Optional<GuestDepositApplication> concurrentCheck = depositAppRepository.findByPropertyIdAndIdempotencyKey(
                    property.getId(), cleanIdempotencyKey
            );
            if (concurrentCheck.isPresent()) {
                GuestDepositApplication existing = concurrentCheck.get();
                if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                    throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
                }
                log.info("Concurrent deposit application insert detected; replaying saved record for key [{}]", cleanIdempotencyKey);
                return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
            }
            throw ex;
        }

        // 10. FOLIO AUDIT EVENT:
        String auditPayload = String.format(
                "{\"applicationNumber\":\"%s\",\"receiptNumber\":\"%s\",\"amount\":%s,\"journalEntryNumber\":\"%s\",\"idempotencyKey\":\"%s\"}",
                applicationNumber, receipt.getReceiptNumber(), requestedAmount, journalEntryNumber, cleanIdempotencyKey
        );
        folioAuditEventRepository.save(new GuestFolioAuditEvent(
                property.getId(), folio.getId(), actor, FolioAuditAction.DEPOSIT_APPLIED, auditPayload
        ));

        // 11. COMPLETE IDEMPOTENCY CLAIM:
        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), savedApp.getId(), 201);
        }

        return new IdempotentResult<>(mapToResponse(savedApp), false, cleanIdempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<DepositApplicationResponse> getDepositApplicationsForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        List<GuestDepositApplication> apps = depositAppRepository
                .findByPropertyIdAndFolioIdOrderByAppliedAtAsc(folio.getPropertyId(), folio.getId());

        List<DepositApplicationResponse> responses = new ArrayList<>(apps.size());
        for (GuestDepositApplication app : apps) {
            responses.add(mapToResponse(app));
        }
        return responses;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DepositApplicationResponse> getDepositApplicationsForReceipt(UUID receiptId) {
        GuestAdvanceReceipt receipt = advanceReceiptRepository.findById(receiptId)
                .orElseThrow(() -> new ResourceNotFoundException("Advance receipt not found with id: " + receiptId));

        List<GuestDepositApplication> apps = depositAppRepository
                .findByPropertyIdAndAdvanceReceiptIdOrderByAppliedAtAsc(receipt.getPropertyId(), receipt.getId());

        List<DepositApplicationResponse> responses = new ArrayList<>(apps.size());
        for (GuestDepositApplication app : apps) {
            responses.add(mapToResponse(app));
        }
        return responses;
    }

    private DepositApplicationResponse mapToResponse(GuestDepositApplication app) {
        String receiptNumber = advanceReceiptRepository.findById(app.getAdvanceReceiptId())
                .map(GuestAdvanceReceipt::getReceiptNumber)
                .orElse("UNKNOWN");
        String debitCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, app.getDebitAccountId()
        );
        String creditCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, app.getCreditAccountId()
        );
        String journalNumber = jdbcTemplate.queryForObject(
                "SELECT entry_number FROM finance_journal_entries WHERE id = ?", String.class, app.getJournalEntryId()
        );
        return depositAppMapper.toResponse(app, receiptNumber, debitCode, creditCode, journalNumber);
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
            LocalDate date, String idempotencyKey, UUID applicationId, String actor,
            String folioNumber, String receiptNumber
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
                    'INR', ?, ?, 'DEPOSIT_APPLICATION', ?,
                    ?, 0.00, ?
                );
                """;
        String description = "Advance Deposit Applied - " + receiptNumber + " against " + folioNumber;
        jdbcTemplate.update(
                sql,
                journalEntryId, propertyId, periodId, entryNumber,
                Date.valueOf(date), Date.valueOf(date),
                description, folioNumber, applicationId,
                idempotencyKey, actor
        );
    }

    private void insertJournalLines(
            UUID propertyId, UUID journalEntryId, UUID debitAccountId, UUID creditAccountId,
            BigDecimal amount, GuestFolio folio, GuestAdvanceReceipt receipt
    ) {
        String lineSql = """
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, account_id,
                    line_number, debit_amount, credit_amount, description,
                    reservation_id, guest_id, entity_type, entity_id
                ) VALUES (
                    gen_random_uuid(), ?, ?, ?,
                    ?, ?, ?, ?,
                    ?, ?, ?, ?
                );
                """;

        // Line 1: Debit Advance Guest Deposits (2100) - reduces deposit liability
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, debitAccountId,
                1, amount, BigDecimal.ZERO, "Apply Advance Deposit - " + receipt.getReceiptNumber(),
                folio.getReservationId(), folio.getGuestId(), "FOLIO", folio.getId()
        );

        // Line 2: Credit Guest Accounts Receivable (1100) - reduces guest receivable
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, creditAccountId,
                2, BigDecimal.ZERO, amount, "Guest AR Credit - Applied Deposit " + receipt.getReceiptNumber(),
                folio.getReservationId(), folio.getGuestId(), "FOLIO", folio.getId()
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

    private String resolveCurrentActor() {
        return staffAuthorizationService.getCurrentPrincipal()
                .map(p -> p.staffUserId() != null ? p.staffUserId().toString() : p.email())
                .orElse("SYSTEM");
    }
}
