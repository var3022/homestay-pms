package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;
import com.homestay.pms_backend.entity.GuestAdvanceReceipt;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.GuestFolioAuditEvent;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.AdvanceReceiptStatus;
import com.homestay.pms_backend.enums.FolioAuditAction;
import com.homestay.pms_backend.enums.FolioStatus;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.AdvanceReceiptMapper;
import com.homestay.pms_backend.repository.GuestAdvanceReceiptRepository;
import com.homestay.pms_backend.repository.GuestFolioAuditEventRepository;
import com.homestay.pms_backend.repository.GuestFolioRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.service.AdvanceReceiptService;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
import lombok.RequiredArgsConstructor;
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
public class AdvanceReceiptServiceImpl implements AdvanceReceiptService {

    private static final Logger log = LoggerFactory.getLogger(AdvanceReceiptServiceImpl.class);

    private final GuestAdvanceReceiptRepository guestAdvanceReceiptRepository;
    private final GuestFolioRepository guestFolioRepository;
    private final GuestFolioAuditEventRepository guestFolioAuditEventRepository;
    private final ReservationRepository reservationRepository;
    private final PropertyRepository propertyRepository;
    private final JdbcTemplate jdbcTemplate;
    private final StaffAuthorizationService staffAuthorizationService;
    private final IdempotencyFingerprintService fingerprintService;
    private final AdvanceReceiptMapper advanceReceiptMapper;
    private final IdempotencyService idempotencyService;

    @Autowired
    public AdvanceReceiptServiceImpl(
            GuestAdvanceReceiptRepository guestAdvanceReceiptRepository,
            GuestFolioRepository guestFolioRepository,
            GuestFolioAuditEventRepository guestFolioAuditEventRepository,
            ReservationRepository reservationRepository,
            PropertyRepository propertyRepository,
            JdbcTemplate jdbcTemplate,
            StaffAuthorizationService staffAuthorizationService,
            IdempotencyFingerprintService fingerprintService,
            AdvanceReceiptMapper advanceReceiptMapper,
            @Autowired(required = false) IdempotencyService idempotencyService
    ) {
        this.guestAdvanceReceiptRepository = guestAdvanceReceiptRepository;
        this.guestFolioRepository = guestFolioRepository;
        this.guestFolioAuditEventRepository = guestFolioAuditEventRepository;
        this.reservationRepository = reservationRepository;
        this.propertyRepository = propertyRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.staffAuthorizationService = staffAuthorizationService;
        this.fingerprintService = fingerprintService;
        this.advanceReceiptMapper = advanceReceiptMapper;
        this.idempotencyService = idempotencyService;
    }

    @Override
    @Transactional
    public AdvanceReceiptResponse recordAdvanceReceipt(UUID folioId, String idempotencyKey, AdvanceReceiptCreateRequest request) {
        return recordAdvanceReceiptIdempotent(folioId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<AdvanceReceiptResponse> recordAdvanceReceiptIdempotent(UUID folioId, String idempotencyKey, AdvanceReceiptCreateRequest request) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required for advance receipts");
        }
        String cleanIdempotencyKey = idempotencyKey.trim();
        if (cleanIdempotencyKey.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters");
        }

        // Validate basic request invariants
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Payment amount must be strictly greater than 0.00");
        }
        BigDecimal amount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        if (request.getPaymentMethod() == null) {
            throw new BusinessValidationException("Payment method is required");
        }

        // Fetch and lock reservation to serialize concurrent financial modifications on this folio
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (folio.getStatus() != FolioStatus.OPEN) {
            throw new BusinessValidationException("Cannot record advance receipts for folio with status: " + folio.getStatus());
        }

        Property property = propertyRepository.findById(folio.getPropertyId())
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + folio.getPropertyId()));

        // Financial Date Validation (Review 4)
        String tz = property.getTimezone() != null && !property.getTimezone().isBlank() ? property.getTimezone() : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));
        LocalDate paymentDate = request.getPaymentDate() != null ? request.getPaymentDate() : propertyToday;

        if (paymentDate.isAfter(propertyToday)) {
            throw new BusinessValidationException("Future-dated advance receipts cannot be posted as received. Property current date is " + propertyToday);
        }

        if (paymentDate.isBefore(propertyToday)) {
            boolean canBackdate = staffAuthorizationService != null
                    && (staffAuthorizationService.isGlobalSuperAdmin()
                    || staffAuthorizationService.hasPropertyRole(property.getId(), StaffRole.PROPERTY_ADMIN));
            if (!canBackdate) {
                throw new BusinessValidationException("Receptionists are not authorized to backdate advance receipts. Payment date must match current property date: " + propertyToday);
            }
        }

        // Check property locked accounting date
        LocalDate lockedUntil = jdbcTemplate.query(
                "SELECT books_locked_until_date FROM property_financial_settings WHERE property_id = ?",
                rs -> rs.next() ? rs.getObject("books_locked_until_date", LocalDate.class) : null,
                property.getId()
        );
        if (lockedUntil != null && !paymentDate.isAfter(lockedUntil)) {
            throw new BusinessValidationException("Accounting date " + paymentDate + " is in a locked accounting period (books locked until " + lockedUntil + ")");
        }

        // Verification requirement for UPI and Bank Transfer (Review 3)
        String externalRef = request.getExternalReference() != null ? request.getExternalReference().trim() : null;
        String verificationNotes = request.getVerificationNotes() != null ? request.getVerificationNotes().trim() : null;
        if (request.getPaymentMethod() == PaymentMethod.UPI || request.getPaymentMethod() == PaymentMethod.BANK_TRANSFER) {
            if (externalRef == null || externalRef.isEmpty()) {
                throw new BusinessValidationException("External transaction reference (e.g. UTR / transaction ID) is required for " + request.getPaymentMethod());
            }
            if (request.getVerified() == null || !request.getVerified()) {
                throw new BusinessValidationException(request.getPaymentMethod() + " advance receipts must be explicitly verified against bank credit before posting");
            }
            if (verificationNotes == null || verificationNotes.isEmpty()) {
                throw new BusinessValidationException("Verification notes or evidence reference (e.g. bank statement confirmation, bank SMS alert) is required for " + request.getPaymentMethod());
            }
        } else if (request.getPaymentMethod() == PaymentMethod.CASH) {
            if (externalRef == null || externalRef.isEmpty()) {
                externalRef = "CASH";
            }
        }

        // Generate canonical fingerprint
        String requestFingerprint = fingerprintService.generateAdvanceReceiptFingerprint(folioId, request);

        // Acquire lock on parent reservation
        reservationRepository.findByIdForUpdate(folio.getReservationId())
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + folio.getReservationId()));

        // STEP 1: Durable Financial Idempotency Check (survives api_idempotency_keys expiry/purging)
        Optional<GuestAdvanceReceipt> existingOpt = guestAdvanceReceiptRepository.findByPropertyIdAndIdempotencyKey(
                folio.getPropertyId(), cleanIdempotencyKey
        );

        if (existingOpt.isPresent()) {
            GuestAdvanceReceipt existing = existingOpt.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for advance receipt idempotency key [{}]: expected [{}], got [{}]",
                        cleanIdempotencyKey, existing.getRequestFingerprint(), requestFingerprint);
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            log.info("Replaying existing advance receipt [{}] for idempotency key [{}]", existing.getReceiptNumber(), cleanIdempotencyKey);
            return new IdempotentResult<>(mapReceiptResponse(existing), true, cleanIdempotencyKey);
        }

        // STEP 2: HTTP Idempotency Claim (for concurrent IN_PROGRESS detection)
        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.RECORD_ADVANCE_RECEIPT,
                    principalId,
                    cleanIdempotencyKey,
                    requestFingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                GuestAdvanceReceipt existing = guestAdvanceReceiptRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Advance receipt not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapReceiptResponse(existing), true, cleanIdempotencyKey);
            }
        }

        // Resolve open accounting period
        UUID periodId = findOpenAccountingPeriod(property.getId(), paymentDate);

        // Resolve debit and credit accounts
        String debitAccountCode = resolveDebitAccountCode(request.getPaymentMethod());
        UUID debitAccountId = findPostingAccount(property.getId(), debitAccountCode);
        String creditAccountCode = "2100";
        UUID creditAccountId = findPostingAccount(property.getId(), creditAccountCode);

        // Generate sequence numbers
        String journalEntryNumber = "JE-" + property.getCode() + "-" + guestAdvanceReceiptRepository.getNextJournalSequenceValue();
        String receiptNumber = "REC-" + property.getCode() + "-" + guestAdvanceReceiptRepository.getNextReceiptSequenceValue();
        String actor = resolveCurrentActor();
        UUID journalEntryId = UUID.randomUUID();
        UUID receiptId = UUID.randomUUID();

        // 1. Create balanced V7 journal entry in DRAFT
        insertJournalEntryDraft(
                journalEntryId, property.getId(), periodId, journalEntryNumber,
                paymentDate, cleanIdempotencyKey, receiptId, actor, folio.getFolioNumber()
        );

        // 2. Create journal lines (Line 1: Debit Cash/Bank; Line 2: Credit Guest Advance Deposit Liability)
        insertJournalLines(
                property.getId(), journalEntryId, debitAccountId, creditAccountId,
                amount, folio, receiptId, receiptNumber, request.getPaymentMethod()
        );

        // 3. Invoke V7 stored procedure fn_post_journal_entry
        executePostJournalEntry(journalEntryId, actor);

        // 4. Create GuestAdvanceReceipt record in POSTED status
        GuestAdvanceReceipt receipt = new GuestAdvanceReceipt();
        receipt.setId(receiptId);
        receipt.setPropertyId(property.getId());
        receipt.setFolioId(folio.getId());
        receipt.setReservationId(folio.getReservationId());
        receipt.setGuestId(folio.getGuestId());
        receipt.setReceiptNumber(receiptNumber);
        receipt.setPaymentMethod(request.getPaymentMethod());
        receipt.setAmount(amount);
        receipt.setCurrency("INR");
        receipt.setStatus(AdvanceReceiptStatus.POSTED);
        receipt.setVerificationMode(
                request.getPaymentMethod() == PaymentMethod.CASH
                        ? PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED
                        : PaymentVerificationMode.MANUAL_STAFF_ATTESTATION
        );
        receipt.setDebitAccountId(debitAccountId);
        receipt.setCreditAccountId(creditAccountId);
        receipt.setJournalEntryId(journalEntryId);
        receipt.setExternalReference(externalRef);
        receipt.setVerifiedAt(Instant.now());
        receipt.setVerifiedBy(actor);
        receipt.setVerificationNotes(verificationNotes);
        receipt.setIdempotencyKey(cleanIdempotencyKey);
        receipt.setRequestFingerprint(requestFingerprint);
        receipt.setReceivedAt(Instant.now());
        receipt.setCreatedBy(actor);
        receipt.setUpdatedBy(actor);

        GuestAdvanceReceipt savedReceipt;
        try {
            savedReceipt = guestAdvanceReceiptRepository.saveAndFlush(receipt);
        } catch (DataIntegrityViolationException dive) {
            // Check if concurrent thread won the race for the same idempotency key
            Optional<GuestAdvanceReceipt> concurrentOpt = guestAdvanceReceiptRepository.findByPropertyIdAndIdempotencyKey(
                    property.getId(), cleanIdempotencyKey
            );
            if (concurrentOpt.isPresent()) {
                GuestAdvanceReceipt winner = concurrentOpt.get();
                if (!winner.getRequestFingerprint().equals(requestFingerprint)) {
                    throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
                }
                return new IdempotentResult<>(mapReceiptResponse(winner), true, cleanIdempotencyKey);
            }
            throw dive;
        }

        // Complete HTTP idempotency claim
        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), savedReceipt.getId(), 201);
        }

        // 5. Emit GuestFolioAuditEvent
        String auditPayload = String.format(
                "{\"receiptNumber\":\"%s\",\"amount\":%s,\"paymentMethod\":\"%s\",\"journalEntryNumber\":\"%s\",\"idempotencyKey\":\"%s\"}",
                receiptNumber, amount, request.getPaymentMethod(), journalEntryNumber, cleanIdempotencyKey
        );
        guestFolioAuditEventRepository.save(new GuestFolioAuditEvent(
                property.getId(), folio.getId(), actor, FolioAuditAction.ADVANCE_RECEIPT_POSTED, auditPayload
        ));

        AdvanceReceiptResponse response = advanceReceiptMapper.toResponse(savedReceipt, debitAccountCode, creditAccountCode, journalEntryNumber);
        return new IdempotentResult<>(response, false, cleanIdempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<AdvanceReceiptResponse> getAdvanceReceiptsForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        List<GuestAdvanceReceipt> receipts = guestAdvanceReceiptRepository
                .findByPropertyIdAndFolioIdOrderByReceivedAtAsc(folio.getPropertyId(), folio.getId());

        List<AdvanceReceiptResponse> responses = new ArrayList<>(receipts.size());
        for (GuestAdvanceReceipt r : receipts) {
            responses.add(mapReceiptResponse(r));
        }
        return responses;
    }

    private AdvanceReceiptResponse mapReceiptResponse(GuestAdvanceReceipt receipt) {
        String debitCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, receipt.getDebitAccountId()
        );
        String creditCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, receipt.getCreditAccountId()
        );
        String journalNumber = jdbcTemplate.queryForObject(
                "SELECT entry_number FROM finance_journal_entries WHERE id = ?", String.class, receipt.getJournalEntryId()
        );
        return advanceReceiptMapper.toResponse(receipt, debitCode, creditCode, journalNumber);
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

    private String resolveDebitAccountCode(PaymentMethod method) {
        if (method == PaymentMethod.CASH) {
            return "1010"; // Cash on Hand
        }
        return "1020"; // Operating Bank Account (for UPI & Bank Transfer)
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
            LocalDate date, String idempotencyKey, UUID receiptId, String actor, String folioNumber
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
                    'INR', ?, 'ADVANCE', 'ADVANCE_RECEIPT', ?,
                    ?, 0.00, ?
                );
                """;
        String description = "Advance receipt for Folio " + folioNumber;
        jdbcTemplate.update(
                sql,
                journalEntryId, propertyId, periodId, entryNumber,
                Date.valueOf(date), Date.valueOf(date),
                description, receiptId,
                idempotencyKey, actor
        );
    }

    private void insertJournalLines(
            UUID propertyId, UUID journalEntryId, UUID debitAccountId, UUID creditAccountId,
            BigDecimal amount, GuestFolio folio, UUID receiptId, String receiptNumber, PaymentMethod method
    ) {
        String lineSql = """
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, account_id,
                    line_number, debit_amount, credit_amount, description,
                    reservation_id, guest_id, entity_type, entity_id
                ) VALUES (
                    gen_random_uuid(), ?, ?, ?,
                    ?, ?, ?, ?,
                    ?, ?, 'ADVANCE_RECEIPT', ?
                );
                """;

        // Line 1: Debit Cash or Bank Account
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, debitAccountId,
                1, amount, BigDecimal.ZERO, "Advance payment via " + method + " (" + receiptNumber + ")",
                folio.getReservationId(), folio.getGuestId(), receiptId
        );

        // Line 2: Credit Guest Advance Deposits Liability (Account 2100)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, creditAccountId,
                2, BigDecimal.ZERO, amount, "Advance guest deposit liability for Folio " + folio.getFolioNumber(),
                folio.getReservationId(), folio.getGuestId(), receiptId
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
