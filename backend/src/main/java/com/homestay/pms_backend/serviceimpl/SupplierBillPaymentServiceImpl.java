package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.SupplierBillPaymentCreateRequest;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentResponse;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentSummaryResponse;
import com.homestay.pms_backend.entity.FinanceVendor;
import com.homestay.pms_backend.entity.OperatingExpense;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.SupplierBillPayment;
import com.homestay.pms_backend.enums.DerivedBillPaymentStatus;
import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.OperatingExpenseStatus;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.enums.SupplierPaymentMethod;
import com.homestay.pms_backend.enums.SupplierPaymentStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.SupplierBillPaymentMapper;
import com.homestay.pms_backend.repository.FinanceVendorRepository;
import com.homestay.pms_backend.repository.OperatingExpenseRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.SupplierBillPaymentRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
import com.homestay.pms_backend.service.SupplierBillPaymentService;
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
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

@Service
public class SupplierBillPaymentServiceImpl implements SupplierBillPaymentService {

    private static final Logger log = LoggerFactory.getLogger(SupplierBillPaymentServiceImpl.class);

    public static final String ACCOUNTS_PAYABLE_CODE = "2010";
    public static final String CASH_ACCOUNT_CODE = "1010";
    public static final String BANK_ACCOUNT_CODE = "1020";
    public static final String JOURNAL_SOURCE_TYPE = "SUPPLIER_BILL_PAYMENT";

    private final SupplierBillPaymentRepository paymentRepository;
    private final OperatingExpenseRepository expenseRepository;
    private final FinanceVendorRepository vendorRepository;
    private final PropertyRepository propertyRepository;
    private final JdbcTemplate jdbcTemplate;
    private final StaffAuthorizationService staffAuthorizationService;
    private final IdempotencyFingerprintService fingerprintService;
    private final SupplierBillPaymentMapper paymentMapper;
    private final IdempotencyService idempotencyService;

    @Autowired
    public SupplierBillPaymentServiceImpl(
            SupplierBillPaymentRepository paymentRepository,
            OperatingExpenseRepository expenseRepository,
            FinanceVendorRepository vendorRepository,
            PropertyRepository propertyRepository,
            JdbcTemplate jdbcTemplate,
            StaffAuthorizationService staffAuthorizationService,
            IdempotencyFingerprintService fingerprintService,
            SupplierBillPaymentMapper paymentMapper,
            @Autowired(required = false) IdempotencyService idempotencyService
    ) {
        this.paymentRepository = paymentRepository;
        this.expenseRepository = expenseRepository;
        this.vendorRepository = vendorRepository;
        this.propertyRepository = propertyRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.staffAuthorizationService = staffAuthorizationService;
        this.fingerprintService = fingerprintService;
        this.paymentMapper = paymentMapper;
        this.idempotencyService = idempotencyService;
    }

    @Override
    @Transactional
    public SupplierBillPaymentResponse recordPayment(
            UUID propertyId,
            UUID expenseId,
            String idempotencyKey,
            SupplierBillPaymentCreateRequest request
    ) {
        return recordPaymentIdempotent(propertyId, expenseId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<SupplierBillPaymentResponse> recordPaymentIdempotent(
            UUID propertyId,
            UUID expenseId,
            String idempotencyKey,
            SupplierBillPaymentCreateRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required for supplier bill payments");
        }
        String cleanIdempotencyKey = idempotencyKey.trim();
        if (cleanIdempotencyKey.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters");
        }

        if (request == null) {
            throw new BusinessValidationException("Supplier bill payment request payload is required");
        }
        if (request.getPaymentMethod() == null) {
            throw new BusinessValidationException("Payment method is required (CASH_PAYMENT or BANK_PAYMENT)");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Payment amount must be strictly greater than 0.00");
        }
        if (request.getAmount().stripTrailingZeros().scale() > 2) {
            throw new BusinessValidationException("Payment amount must not exceed 2 decimal places");
        }
        BigDecimal amount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        String currency = request.getCurrency() != null && !request.getCurrency().trim().isEmpty()
                ? request.getCurrency().trim().toUpperCase(Locale.ROOT)
                : "INR";
        if (!"INR".equals(currency)) {
            throw new BusinessValidationException("Unsupported currency '" + currency + "'. Only INR is supported.");
        }

        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        String tz = property.getTimezone() != null && !property.getTimezone().isBlank() ? property.getTimezone() : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));
        LocalDate paymentDate = request.getPaymentDate() != null ? request.getPaymentDate() : propertyToday;
        LocalDate accountingDate = request.getAccountingDate() != null ? request.getAccountingDate() : propertyToday;

        if (paymentDate.isAfter(propertyToday) || accountingDate.isAfter(propertyToday)) {
            throw new BusinessValidationException("Future-dated supplier payments cannot be posted. Property current date is " + propertyToday);
        }

        boolean isSuperAdmin = staffAuthorizationService != null && staffAuthorizationService.isGlobalSuperAdmin();
        if (accountingDate.isBefore(propertyToday) && !isSuperAdmin) {
            throw new BusinessValidationException("Property staff cannot backdate supplier bill payments. Accounting date must match property current date: " + propertyToday);
        }

        // Verification evidence contract
        String externalRef = trimToNull(request.getExternalReference(), 128);
        String verificationNotes = trimToNull(request.getVerificationNotes(), 500);
        PaymentVerificationMode verificationMode;

        if (request.getPaymentMethod() == SupplierPaymentMethod.CASH_PAYMENT) {
            if (!Boolean.TRUE.equals(request.getCashDisbursementAcknowledged())) {
                throw new BusinessValidationException("Physical cash disbursement acknowledgement is required for CASH_PAYMENT");
            }
            if (verificationNotes == null) {
                throw new BusinessValidationException("Verification notes documenting physical cash disbursement are required for CASH_PAYMENT");
            }
            if (externalRef == null) {
                externalRef = "CASH";
            }
            verificationMode = PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED;
        } else if (request.getPaymentMethod() == SupplierPaymentMethod.BANK_PAYMENT) {
            if (externalRef == null) {
                throw new BusinessValidationException("External bank payment reference (e.g. UTR / NEFT / IMPS ID) is required for BANK_PAYMENT");
            }
            if (!Boolean.TRUE.equals(request.getBankDebitVerified())) {
                throw new BusinessValidationException("Manual bank-debit attestation confirmation is required for BANK_PAYMENT");
            }
            if (verificationNotes == null) {
                throw new BusinessValidationException("Manual bank-debit verification evidence notes are required for BANK_PAYMENT");
            }
            verificationMode = PaymentVerificationMode.MANUAL_STAFF_ATTESTATION;
        } else {
            throw new BusinessValidationException("Unsupported payment method: " + request.getPaymentMethod());
        }

        String requestFingerprint = fingerprintService.generateSupplierBillPaymentFingerprint(property.getId(), expenseId, request);

        // STEP 1: Durable Financial Idempotency Check
        Optional<SupplierBillPayment> durableExisting = paymentRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanIdempotencyKey
        );
        if (durableExisting.isPresent()) {
            SupplierBillPayment existing = durableExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for supplier payment idempotency key [{}]: expected [{}], got [{}]",
                        cleanIdempotencyKey, existing.getRequestFingerprint(), requestFingerprint);
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            log.info("Replaying existing supplier bill payment [{}] for key [{}]", existing.getPaymentNumber(), cleanIdempotencyKey);
            return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
        }

        // STEP 2: HTTP Idempotency Claim
        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.PAY_SUPPLIER_BILL,
                    principalId,
                    cleanIdempotencyKey,
                    requestFingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                SupplierBillPayment existing = paymentRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Supplier bill payment not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
            }
        }

        // STEP 3: Lock the original operating_expenses row FOR UPDATE (prevents concurrent overpayment)
        OperatingExpense sourceBill = expenseRepository.findById(expenseId)
                .orElseThrow(() -> new ResourceNotFoundException("Operating expense bill not found with id: " + expenseId));

        if (!sourceBill.getPropertyId().equals(property.getId())) {
            throw new BusinessValidationException("Operating expense bill does not belong to the target property");
        }

        jdbcTemplate.queryForObject(
                "SELECT fn_lock_operating_expense_for_payment(?, ?)",
                UUID.class,
                property.getId(),
                sourceBill.getId()
        );

        // Double-check durable idempotency post-lock
        Optional<SupplierBillPayment> postLockExisting = paymentRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanIdempotencyKey
        );
        if (postLockExisting.isPresent()) {
            SupplierBillPayment existing = postLockExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
        }

        if (request.getPaymentMethod() == SupplierPaymentMethod.BANK_PAYMENT) {
            Integer duplicateBankRefCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM supplier_bill_payments WHERE property_id = ? AND payment_method = 'BANK_PAYMENT' AND status = 'POSTED' AND LOWER(TRIM(external_reference)) = LOWER(TRIM(?))",
                    Integer.class,
                    property.getId(),
                    externalRef
            );
            if (duplicateBankRefCount != null && duplicateBankRefCount > 0) {
                throw new BusinessValidationException("Bank payment reference '" + externalRef + "' has already been used for a posted supplier payment in this property.");
            }
        }

        // STEP 4: Validate Source Bill Eligibility & Vendor Integrity
        if (sourceBill.getStatus() != OperatingExpenseStatus.POSTED) {
            throw new BusinessValidationException("Supplier payments can only be recorded against POSTED bills");
        }
        if (sourceBill.getPaymentType() != ExpensePaymentType.VENDOR_BILL_UNPAID) {
            throw new BusinessValidationException("Supplier payments are only allowed for VENDOR_BILL_UNPAID bills (bill paymentType is "
                    + sourceBill.getPaymentType() + ")");
        }
        if (!sourceBill.getCurrency().equals(currency)) {
            throw new BusinessValidationException("Payment currency (" + currency + ") must match original bill currency (" + sourceBill.getCurrency() + ")");
        }
        if (sourceBill.getVendorId() == null) {
            throw new BusinessValidationException("Source unpaid vendor bill has no associated vendor");
        }

        FinanceVendor vendor = vendorRepository.findById(sourceBill.getVendorId())
                .orElseThrow(() -> new ResourceNotFoundException("Vendor not found with id: " + sourceBill.getVendorId()));
        if (!vendor.getPropertyId().equals(property.getId())) {
            throw new BusinessValidationException("Vendor does not belong to the target property");
        }

        // STEP 5: Calculate Remaining Payable Bounds
        BigDecimal totalPostedPayments = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM supplier_bill_payments WHERE operating_expense_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                sourceBill.getId()
        );
        if (totalPostedPayments == null) {
            totalPostedPayments = BigDecimal.ZERO;
        }
        BigDecimal originalBillAmount = sourceBill.getAmount().setScale(2, RoundingMode.HALF_UP);
        BigDecimal outstandingBalance = originalBillAmount.subtract(totalPostedPayments).setScale(2, RoundingMode.HALF_UP);

        if (outstandingBalance.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Vendor bill " + sourceBill.getExpenseNumber() + " is already fully paid (outstanding balance is 0.00)");
        }
        if (amount.compareTo(outstandingBalance) > 0) {
            throw new BusinessValidationException("Requested payment amount (" + amount + ") exceeds remaining outstanding payable ("
                    + outstandingBalance + ") for bill " + sourceBill.getExpenseNumber());
        }

        // STEP 6: Accounting Period & Lock Date Validation (does NOT require V20 tax-policy re-approval)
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

        // STEP 7: Server-side Account Resolution (Dr 2010 matching original bill, Cr 1010/1020)
        UUID apAccountId = findPostingAccount(property.getId(), ACCOUNTS_PAYABLE_CODE);
        if (!apAccountId.equals(sourceBill.getCreditAccountId())) {
            throw new BusinessValidationException("Resolved Accounts Payable account 2010 does not match original bill payable account");
        }
        String creditAccountCode = request.getPaymentMethod() == SupplierPaymentMethod.CASH_PAYMENT
                ? CASH_ACCOUNT_CODE
                : BANK_ACCOUNT_CODE;
        UUID creditAccountId = findPostingAccount(property.getId(), creditAccountCode);

        String actor = resolveCurrentActor();
        UUID paymentId = UUID.randomUUID();
        UUID journalEntryId = UUID.randomUUID();

        Long nextPaySeq = paymentRepository.getNextPaymentSequenceValue();
        String paymentNumber = "PAY-" + property.getCode() + "-" + nextPaySeq;

        Long nextJournalSeq = paymentRepository.getNextJournalSequenceValue();
        String journalEntryNumber = "JE-" + property.getCode() + "-" + nextJournalSeq;

        // STEP 8: Atomic V7 Journal Entry Draft, Lines, and Posting
        insertJournalEntryDraft(
                journalEntryId, property.getId(), periodId, journalEntryNumber,
                paymentDate, accountingDate, currency, cleanIdempotencyKey,
                paymentId, paymentNumber, sourceBill.getExpenseNumber(), vendor.getVendorName(), actor
        );

        insertJournalLines(
                property.getId(), journalEntryId, apAccountId, creditAccountId,
                amount, paymentNumber, sourceBill.getExpenseNumber(), vendor
        );

        executePostJournalEntry(journalEntryId, actor);

        // STEP 9: Persist Immutable Supplier Bill Payment
        Instant now = Instant.now();
        SupplierBillPayment payment = new SupplierBillPayment();
        payment.setId(paymentId);
        payment.setPropertyId(property.getId());
        payment.setOperatingExpenseId(sourceBill.getId());
        payment.setVendorId(vendor.getId());
        payment.setPaymentNumber(paymentNumber);
        payment.setPaymentMethod(request.getPaymentMethod());
        payment.setAmount(amount);
        payment.setCurrency(currency);
        payment.setPaymentDate(paymentDate);
        payment.setAccountingDate(accountingDate);
        payment.setStatus(SupplierPaymentStatus.POSTED);
        payment.setVerificationMode(verificationMode);
        payment.setExternalReference(externalRef);
        payment.setVerifiedAt(now);
        payment.setVerifiedBy(actor);
        payment.setVerificationNotes(verificationNotes);
        payment.setDebitAccountId(apAccountId);
        payment.setCreditAccountId(creditAccountId);
        payment.setJournalEntryId(journalEntryId);
        payment.setIdempotencyKey(cleanIdempotencyKey);
        payment.setRequestFingerprint(requestFingerprint);
        payment.setPostedAt(now);
        payment.setCreatedAt(now);
        payment.setCreatedBy(actor);

        SupplierBillPayment saved;
        try {
            saved = paymentRepository.saveAndFlush(payment);
        } catch (DataIntegrityViolationException dive) {
            Optional<SupplierBillPayment> concurrentOpt = paymentRepository.findByPropertyIdAndIdempotencyKey(
                    property.getId(), cleanIdempotencyKey
            );
            if (concurrentOpt.isPresent()) {
                SupplierBillPayment winner = concurrentOpt.get();
                if (!winner.getRequestFingerprint().equals(requestFingerprint)) {
                    throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
                }
                return new IdempotentResult<>(mapToResponse(winner), true, cleanIdempotencyKey);
            }
            if (request.getPaymentMethod() == SupplierPaymentMethod.BANK_PAYMENT
                    && dive.getMessage() != null
                    && dive.getMessage().contains("uq_sup_pay_bank_ext_ref")) {
                throw new BusinessValidationException("Bank payment reference '" + externalRef + "' has already been used for a posted supplier payment in this property.");
            }
            throw dive;
        }

        // STEP 10: Emit Finance Audit Event
        String auditPayload = String.format(
                "{\"paymentNumber\":\"%s\",\"expenseNumber\":\"%s\",\"vendorId\":\"%s\",\"vendorName\":\"%s\",\"method\":\"%s\",\"amount\":%s,\"journalEntryNumber\":\"%s\",\"idempotencyKey\":\"%s\"}",
                paymentNumber, sourceBill.getExpenseNumber(), vendor.getId(), escapeJson(vendor.getVendorName()),
                request.getPaymentMethod(), amount, journalEntryNumber, escapeJson(cleanIdempotencyKey)
        );
        insertFinanceAuditEvent(property.getId(), "SUPPLIER_BILL_PAYMENT_POSTED", "SUPPLIER_BILL_PAYMENT", saved.getId(), auditPayload, actor);

        // STEP 11: Complete HTTP Idempotency Claim
        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), saved.getId(), 201);
        }

        return new IdempotentResult<>(mapToResponse(saved), false, cleanIdempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<SupplierBillPaymentResponse> getPaymentsForBill(UUID propertyId, UUID expenseId) {
        OperatingExpense sourceBill = loadValidatedBillForRead(propertyId, expenseId);
        List<SupplierBillPayment> payments = paymentRepository
                .findByPropertyIdAndOperatingExpenseIdOrderByPaymentDateAscPostedAtAsc(propertyId, sourceBill.getId());
        List<SupplierBillPaymentResponse> responses = new ArrayList<>(payments.size());
        for (SupplierBillPayment p : payments) {
            responses.add(mapToResponse(p));
        }
        return responses;
    }

    @Override
    @Transactional(readOnly = true)
    public SupplierBillPaymentSummaryResponse getPaymentSummaryForBill(UUID propertyId, UUID expenseId) {
        OperatingExpense sourceBill = loadValidatedBillForRead(propertyId, expenseId);
        String vendorName = sourceBill.getVendorId() != null
                ? vendorRepository.findById(sourceBill.getVendorId()).map(FinanceVendor::getVendorName).orElse("UNKNOWN")
                : null;

        BigDecimal originalBillAmount = sourceBill.getAmount().setScale(2, RoundingMode.HALF_UP);

        var stats = jdbcTemplate.queryForMap(
                "SELECT COALESCE(SUM(amount), 0.00) AS total_paid, COUNT(*) AS pay_count FROM supplier_bill_payments WHERE operating_expense_id = ? AND status = 'POSTED'",
                sourceBill.getId()
        );
        BigDecimal totalPaid = ((BigDecimal) stats.get("total_paid")).setScale(2, RoundingMode.HALF_UP);
        int paymentCount = ((Number) stats.get("pay_count")).intValue();
        BigDecimal outstanding = originalBillAmount.subtract(totalPaid).setScale(2, RoundingMode.HALF_UP);

        DerivedBillPaymentStatus derivedStatus;
        if (totalPaid.compareTo(BigDecimal.ZERO) == 0) {
            derivedStatus = DerivedBillPaymentStatus.UNPAID;
        } else if (outstanding.compareTo(BigDecimal.ZERO) == 0) {
            derivedStatus = DerivedBillPaymentStatus.PAID;
        } else {
            derivedStatus = DerivedBillPaymentStatus.PARTIALLY_PAID;
        }

        SupplierBillPaymentSummaryResponse summary = new SupplierBillPaymentSummaryResponse();
        summary.setPropertyId(sourceBill.getPropertyId());
        summary.setOperatingExpenseId(sourceBill.getId());
        summary.setExpenseNumber(sourceBill.getExpenseNumber());
        summary.setVendorId(sourceBill.getVendorId());
        summary.setVendorName(vendorName);
        summary.setCurrency(sourceBill.getCurrency());
        summary.setOriginalBillAmount(originalBillAmount);
        summary.setTotalPostedPayments(totalPaid);
        summary.setOutstandingPayable(outstanding);
        summary.setDerivedPaymentStatus(derivedStatus);
        summary.setPaymentCount(paymentCount);
        return summary;
    }

    private OperatingExpense loadValidatedBillForRead(UUID propertyId, UUID expenseId) {
        propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));
        OperatingExpense bill = expenseRepository.findById(expenseId)
                .orElseThrow(() -> new ResourceNotFoundException("Operating expense bill not found with id: " + expenseId));
        if (!bill.getPropertyId().equals(propertyId)) {
            throw new BusinessValidationException("Operating expense bill does not belong to the target property");
        }
        return bill;
    }

    private SupplierBillPaymentResponse mapToResponse(SupplierBillPayment p) {
        String expenseNumber = expenseRepository.findById(p.getOperatingExpenseId())
                .map(OperatingExpense::getExpenseNumber)
                .orElse("UNKNOWN");
        String vendorName = vendorRepository.findById(p.getVendorId())
                .map(FinanceVendor::getVendorName)
                .orElse("UNKNOWN");
        String debitCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, p.getDebitAccountId()
        );
        String creditCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, p.getCreditAccountId()
        );
        String journalNumber = jdbcTemplate.queryForObject(
                "SELECT entry_number FROM finance_journal_entries WHERE id = ?", String.class, p.getJournalEntryId()
        );
        return paymentMapper.toResponse(p, expenseNumber, vendorName, debitCode, creditCode, journalNumber);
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
            LocalDate paymentDate, LocalDate accountingDate, String currency,
            String idempotencyKey, UUID paymentId, String paymentNumber,
            String expenseNumber, String vendorName, String actor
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
        String description = "Supplier Bill Payment [" + paymentNumber + "] for " + expenseNumber + " - " + vendorName;
        if (description.length() > 255) {
            description = description.substring(0, 255);
        }
        jdbcTemplate.update(
                sql,
                journalEntryId, propertyId, periodId, entryNumber,
                Date.valueOf(paymentDate), Date.valueOf(accountingDate),
                currency, description, paymentNumber, JOURNAL_SOURCE_TYPE, paymentId,
                idempotencyKey, actor
        );
    }

    private void insertJournalLines(
            UUID propertyId, UUID journalEntryId, UUID apAccountId, UUID creditAccountId,
            BigDecimal amount, String paymentNumber, String expenseNumber, FinanceVendor vendor
    ) {
        String lineSql = """
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, account_id,
                    line_number, debit_amount, credit_amount, description,
                    reservation_id, guest_id, entity_type, entity_id
                ) VALUES (
                    gen_random_uuid(), ?, ?, ?,
                    ?, ?, ?, ?,
                    NULL, NULL, 'FINANCE_VENDOR', ?
                );
                """;

        // Line 1: Debit Accounts Payable (2010)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, apAccountId,
                1, amount, BigDecimal.ZERO, "AP Settlement - " + paymentNumber + " (" + expenseNumber + ")",
                vendor.getId()
        );

        // Line 2: Credit Cash (1010) or Operating Bank (1020)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, creditAccountId,
                2, BigDecimal.ZERO, amount, "Supplier Payment Disbursement - " + vendor.getVendorName(),
                vendor.getId()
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
