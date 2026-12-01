package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FinanceVendorCreateRequest;
import com.homestay.pms_backend.dto.request.OperatingExpenseCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceVendorResponse;
import com.homestay.pms_backend.dto.response.OperatingExpenseResponse;
import com.homestay.pms_backend.entity.FinanceVendor;
import com.homestay.pms_backend.entity.OperatingExpense;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.ExpenseSettlementStatus;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.OperatingExpenseCategory;
import com.homestay.pms_backend.enums.OperatingExpenseStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.OperatingExpenseMapper;
import com.homestay.pms_backend.repository.FinanceVendorRepository;
import com.homestay.pms_backend.repository.OperatingExpenseRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
import com.homestay.pms_backend.service.OperatingExpenseService;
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
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class OperatingExpenseServiceImpl implements OperatingExpenseService {

    private static final Logger log = LoggerFactory.getLogger(OperatingExpenseServiceImpl.class);

    public static final String CASH_ACCOUNT_CODE = "1010";
    public static final String BANK_ACCOUNT_CODE = "1020";
    public static final String ACCOUNTS_PAYABLE_CODE = "2010";
    public static final String JOURNAL_SOURCE_TYPE = "OPERATING_EXPENSE";

    private static final Pattern CAPITAL_ASSET_KEYWORD_PATTERN = Pattern.compile(
            "\\b(air conditioner|ac unit|refrigerator|fridge|washing machine|mattress|bed frame|sofa|furniture|wardrobe|computer|laptop|desktop|television|tv|microwave|geyser|inverter)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private static final Pattern ASSET_ACQUISITION_VERB_PATTERN = Pattern.compile(
            "\\b(purchase|buy|bought|acquire|acquisition|new)\\b",
            Pattern.CASE_INSENSITIVE
    );

    private final FinanceVendorRepository vendorRepository;
    private final OperatingExpenseRepository expenseRepository;
    private final PropertyRepository propertyRepository;
    private final JdbcTemplate jdbcTemplate;
    private final StaffAuthorizationService staffAuthorizationService;
    private final IdempotencyFingerprintService fingerprintService;
    private final OperatingExpenseMapper expenseMapper;
    private final IdempotencyService idempotencyService;

    @Autowired
    public OperatingExpenseServiceImpl(
            FinanceVendorRepository vendorRepository,
            OperatingExpenseRepository expenseRepository,
            PropertyRepository propertyRepository,
            JdbcTemplate jdbcTemplate,
            StaffAuthorizationService staffAuthorizationService,
            IdempotencyFingerprintService fingerprintService,
            OperatingExpenseMapper expenseMapper,
            @Autowired(required = false) IdempotencyService idempotencyService
    ) {
        this.vendorRepository = vendorRepository;
        this.expenseRepository = expenseRepository;
        this.propertyRepository = propertyRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.staffAuthorizationService = staffAuthorizationService;
        this.fingerprintService = fingerprintService;
        this.expenseMapper = expenseMapper;
        this.idempotencyService = idempotencyService;
    }

    @Override
    @Transactional
    public FinanceVendorResponse registerVendor(UUID propertyId, FinanceVendorCreateRequest request) {
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        if (request == null || request.getVendorName() == null || request.getVendorName().trim().isEmpty()) {
            throw new BusinessValidationException("Vendor display name is required");
        }
        String cleanName = request.getVendorName().trim();
        if (cleanName.length() > 150) {
            throw new BusinessValidationException("Vendor display name must not exceed 150 characters");
        }

        String actor = resolveCurrentActor();
        Instant now = Instant.now();

        FinanceVendor vendor = new FinanceVendor();
        vendor.setId(UUID.randomUUID());
        vendor.setPropertyId(property.getId());
        vendor.setVendorName(cleanName);
        vendor.setContactEmail(trimToNull(request.getContactEmail(), 150));
        vendor.setContactPhone(trimToNull(request.getContactPhone(), 32));
        vendor.setActive(true);
        vendor.setCreatedAt(now);
        vendor.setCreatedBy(actor);
        vendor.setUpdatedAt(now);
        vendor.setUpdatedBy(actor);

        FinanceVendor saved = vendorRepository.saveAndFlush(vendor);

        String auditPayload = String.format(
                "{\"vendorId\":\"%s\",\"vendorName\":\"%s\",\"active\":true}",
                saved.getId(), escapeJson(saved.getVendorName())
        );
        insertFinanceAuditEvent(property.getId(), "FINANCE_VENDOR_REGISTERED", "FINANCE_VENDOR", saved.getId(), auditPayload, actor);

        return expenseMapper.toVendorResponse(saved, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FinanceVendorResponse> getVendorsForProperty(UUID propertyId) {
        propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        List<FinanceVendor> vendors = vendorRepository.findByPropertyIdOrderByVendorNameAsc(propertyId);
        Map<UUID, BigDecimal> recognizedByVendor = new HashMap<>();
        Map<UUID, BigDecimal> unpaidByVendor = new HashMap<>();

        jdbcTemplate.query(
                "SELECT vendor_id, COALESCE(SUM(amount), 0.00) AS total_recognized, COALESCE(SUM(CASE WHEN settlement_status = 'UNPAID' THEN amount ELSE 0.00 END), 0.00) AS total_unpaid " +
                        "FROM operating_expenses WHERE property_id = ? AND vendor_id IS NOT NULL AND status = 'POSTED' GROUP BY vendor_id",
                rs -> {
                    UUID vId = rs.getObject("vendor_id", UUID.class);
                    recognizedByVendor.put(vId, rs.getBigDecimal("total_recognized"));
                    unpaidByVendor.put(vId, rs.getBigDecimal("total_unpaid"));
                },
                propertyId
        );

        List<FinanceVendorResponse> responses = new ArrayList<>(vendors.size());
        for (FinanceVendor v : vendors) {
            responses.add(expenseMapper.toVendorResponse(
                    v,
                    recognizedByVendor.getOrDefault(v.getId(), BigDecimal.ZERO),
                    unpaidByVendor.getOrDefault(v.getId(), BigDecimal.ZERO)
            ));
        }
        return responses;
    }

    @Override
    @Transactional
    public OperatingExpenseResponse recordExpense(
            UUID propertyId,
            String idempotencyKey,
            OperatingExpenseCreateRequest request
    ) {
        return recordExpenseIdempotent(propertyId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<OperatingExpenseResponse> recordExpenseIdempotent(
            UUID propertyId,
            String idempotencyKey,
            OperatingExpenseCreateRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required for recording operating expenses");
        }
        String cleanIdempotencyKey = idempotencyKey.trim();
        if (cleanIdempotencyKey.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters");
        }

        if (request == null) {
            throw new BusinessValidationException("Operating expense request payload is required");
        }
        if (request.getExpenseCategory() == null) {
            throw new BusinessValidationException("Expense category is required");
        }
        if (request.getPaymentType() == null) {
            throw new BusinessValidationException("Payment type is required (CASH_PAID, BANK_PAID, or VENDOR_BILL_UNPAID)");
        }
        if (request.getAmount() == null || request.getAmount().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Expense amount must be strictly greater than 0.00");
        }
        BigDecimal amount = request.getAmount().setScale(2, RoundingMode.HALF_UP);

        String currency = request.getCurrency() != null && !request.getCurrency().trim().isEmpty()
                ? request.getCurrency().trim().toUpperCase(Locale.ROOT)
                : "INR";
        if (!"INR".equals(currency)) {
            throw new BusinessValidationException("Unsupported currency '" + currency + "'. Only INR is supported.");
        }

        String description = trimToNull(request.getDescription(), 500);
        if (description == null) {
            throw new BusinessValidationException("Expense description is required");
        }

        String evidenceReference = trimToNull(request.getEvidenceReference(), 500);
        if (evidenceReference == null) {
            throw new BusinessValidationException("Supporting receipt, bill, or payment evidence reference is required");
        }

        String vendorInvoiceNumber = trimToNull(request.getVendorInvoiceNumber(), 128);
        if (request.getPaymentType() == ExpensePaymentType.VENDOR_BILL_UNPAID) {
            if (request.getVendorId() == null) {
                throw new BusinessValidationException("Vendor ID is mandatory for unpaid vendor bills (VENDOR_BILL_UNPAID)");
            }
            if (vendorInvoiceNumber == null) {
                throw new BusinessValidationException("Vendor invoice number is mandatory for unpaid vendor bills (VENDOR_BILL_UNPAID)");
            }
        }

        // Conservative capitalization classification guard (no arbitrary rupee threshold)
        ClassificationResult classification = classifyOperatingExpense(request, description);

        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        // Fail-closed Tax-Basis Policy Gate
        validatePropertyExpenseTaxPolicy(property.getId());

        // Financial Date Validation
        String tz = property.getTimezone() != null && !property.getTimezone().isBlank() ? property.getTimezone() : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));
        LocalDate expenseDate = request.getExpenseDate() != null ? request.getExpenseDate() : propertyToday;
        LocalDate accountingDate = request.getAccountingDate() != null ? request.getAccountingDate() : propertyToday;

        if (expenseDate.isAfter(propertyToday) || accountingDate.isAfter(propertyToday)) {
            throw new BusinessValidationException("Future-dated operating expenses cannot be posted. Property current date is " + propertyToday);
        }

        boolean isSuperAdmin = staffAuthorizationService != null && staffAuthorizationService.isGlobalSuperAdmin();
        if (accountingDate.isBefore(propertyToday) && !isSuperAdmin) {
            throw new BusinessValidationException("Property staff cannot backdate operating expense accounting dates. Accounting date must match property current date: " + propertyToday);
        }

        String requestFingerprint = fingerprintService.generateOperatingExpenseFingerprint(property.getId(), request);

        // STEP 1: Durable Financial Idempotency Check
        Optional<OperatingExpense> durableExisting = expenseRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanIdempotencyKey
        );
        if (durableExisting.isPresent()) {
            OperatingExpense existing = durableExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for operating expense idempotency key [{}]: expected [{}], got [{}]",
                        cleanIdempotencyKey, existing.getRequestFingerprint(), requestFingerprint);
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            log.info("Replaying existing operating expense [{}] for key [{}]", existing.getExpenseNumber(), cleanIdempotencyKey);
            return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
        }

        // STEP 2: HTTP Idempotency Claim
        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.RECORD_OPERATING_EXPENSE,
                    principalId,
                    cleanIdempotencyKey,
                    requestFingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                OperatingExpense existing = expenseRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Operating expense not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
            }
        }

        // STEP 3: Validate & Lock Vendor (if provided)
        FinanceVendor vendor = null;
        if (request.getVendorId() != null) {
            vendor = vendorRepository.findById(request.getVendorId())
                    .orElseThrow(() -> new ResourceNotFoundException("Finance vendor not found with id: " + request.getVendorId()));
            if (!vendor.getPropertyId().equals(property.getId())) {
                throw new BusinessValidationException("Vendor does not belong to the target property");
            }
            if (!vendor.isActive()) {
                throw new BusinessValidationException("Cannot record expense for inactive vendor: " + vendor.getVendorName());
            }
            jdbcTemplate.queryForObject("SELECT id FROM finance_vendors WHERE id = ? FOR UPDATE", UUID.class, vendor.getId());
        }

        // Double-check durable idempotency post-lock
        Optional<OperatingExpense> postLockExisting = expenseRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanIdempotencyKey
        );
        if (postLockExisting.isPresent()) {
            OperatingExpense existing = postLockExisting.get();
            if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapToResponse(existing), true, cleanIdempotencyKey);
        }

        // Duplicate vendor invoice check (prevents double-recognizing unpaid bills under different keys)
        if (vendor != null && vendorInvoiceNumber != null) {
            Integer dupInvoiceCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM operating_expenses WHERE property_id = ? AND vendor_id = ? AND LOWER(TRIM(vendor_invoice_number)) = LOWER(TRIM(?)) AND status = 'POSTED'",
                    Integer.class,
                    property.getId(), vendor.getId(), vendorInvoiceNumber
            );
            if (dupInvoiceCount != null && dupInvoiceCount > 0) {
                throw new BusinessValidationException("An expense for vendor '" + vendor.getVendorName()
                        + "' with invoice number '" + vendorInvoiceNumber + "' has already been posted for this property");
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
        String expenseAccountCode = request.getExpenseCategory().getAccountCode();
        String creditAccountCode = resolveCreditAccountCode(request.getPaymentType());
        UUID expenseAccountId = findPostingAccount(property.getId(), expenseAccountCode, "EXPENSE");
        UUID creditAccountId = findPostingAccount(property.getId(), creditAccountCode, null);

        String actor = resolveCurrentActor();
        UUID expenseId = UUID.randomUUID();
        UUID journalEntryId = UUID.randomUUID();

        Long nextExpSeq = expenseRepository.getNextExpenseSequenceValue();
        String expenseNumber = "EXP-" + property.getCode() + "-" + nextExpSeq;

        Long nextJournalSeq = expenseRepository.getNextJournalSequenceValue();
        String journalEntryNumber = "JE-" + property.getCode() + "-" + nextJournalSeq;

        // STEP 6: Atomic V7 Journal Entry Draft, Lines, and Posting
        insertJournalEntryDraft(
                journalEntryId, property.getId(), periodId, journalEntryNumber,
                expenseDate, accountingDate, currency, cleanIdempotencyKey,
                expenseId, expenseNumber, request.getExpenseCategory(), description, actor
        );

        insertJournalLines(
                property.getId(), journalEntryId, expenseAccountId, creditAccountId,
                amount, expenseNumber, request.getPaymentType(), vendor
        );

        executePostJournalEntry(journalEntryId, actor);

        // STEP 7: Persist Immutable Operating Expense Record
        Instant now = Instant.now();
        OperatingExpense expense = new OperatingExpense();
        expense.setId(expenseId);
        expense.setPropertyId(property.getId());
        expense.setVendorId(vendor != null ? vendor.getId() : null);
        expense.setExpenseNumber(expenseNumber);
        expense.setExpenseCategory(request.getExpenseCategory());
        expense.setPaymentType(request.getPaymentType());
        expense.setSettlementStatus(
                request.getPaymentType() == ExpensePaymentType.VENDOR_BILL_UNPAID
                        ? ExpenseSettlementStatus.UNPAID
                        : ExpenseSettlementStatus.PAID
        );
        expense.setDescription(description);
        expense.setVendorInvoiceNumber(vendorInvoiceNumber);
        expense.setEvidenceReference(evidenceReference);
        expense.setExpenseDate(expenseDate);
        expense.setAccountingDate(accountingDate);
        expense.setAmount(amount);
        expense.setCurrency(currency);
        expense.setStatus(OperatingExpenseStatus.POSTED);
        expense.setClassificationDecision(classification.decision());
        expense.setClassificationRationale(classification.rationale());
        expense.setClassifiedBy(actor);
        expense.setExpenseAccountId(expenseAccountId);
        expense.setCreditAccountId(creditAccountId);
        expense.setJournalEntryId(journalEntryId);
        expense.setIdempotencyKey(cleanIdempotencyKey);
        expense.setRequestFingerprint(requestFingerprint);
        expense.setPostedAt(now);
        expense.setCreatedAt(now);
        expense.setCreatedBy(actor);

        OperatingExpense saved;
        try {
            saved = expenseRepository.saveAndFlush(expense);
        } catch (DataIntegrityViolationException dive) {
            Optional<OperatingExpense> concurrentOpt = expenseRepository.findByPropertyIdAndIdempotencyKey(
                    property.getId(), cleanIdempotencyKey
            );
            if (concurrentOpt.isPresent()) {
                OperatingExpense winner = concurrentOpt.get();
                if (!winner.getRequestFingerprint().equals(requestFingerprint)) {
                    throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
                }
                return new IdempotentResult<>(mapToResponse(winner), true, cleanIdempotencyKey);
            }
            if (vendor != null && vendorInvoiceNumber != null) {
                Integer dupInvoiceCount = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM operating_expenses WHERE property_id = ? AND vendor_id = ? AND LOWER(TRIM(vendor_invoice_number)) = LOWER(TRIM(?)) AND status = 'POSTED'",
                        Integer.class,
                        property.getId(), vendor.getId(), vendorInvoiceNumber
                );
                if (dupInvoiceCount != null && dupInvoiceCount > 0) {
                    throw new BusinessValidationException("An expense for vendor '" + vendor.getVendorName()
                            + "' with invoice number '" + vendorInvoiceNumber + "' has already been posted for this property");
                }
            }
            throw dive;
        }

        // STEP 8: Emit Finance Audit Event
        String auditPayload = String.format(
                "{\"expenseNumber\":\"%s\",\"category\":\"%s\",\"paymentType\":\"%s\",\"settlementStatus\":\"%s\",\"classificationDecision\":\"%s\",\"classifiedBy\":\"%s\",\"amount\":%s,\"journalEntryNumber\":\"%s\",\"idempotencyKey\":\"%s\"}",
                expenseNumber, request.getExpenseCategory(), request.getPaymentType(),
                saved.getSettlementStatus(), saved.getClassificationDecision(), escapeJson(actor),
                amount, journalEntryNumber, escapeJson(cleanIdempotencyKey)
        );
        insertFinanceAuditEvent(property.getId(), "OPERATING_EXPENSE_POSTED", "OPERATING_EXPENSE", saved.getId(), auditPayload, actor);

        // STEP 9: Complete HTTP Idempotency Claim
        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), saved.getId(), 201);
        }

        return new IdempotentResult<>(mapToResponse(saved), false, cleanIdempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<OperatingExpenseResponse> getExpensesForProperty(UUID propertyId, UUID vendorId) {
        propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        List<OperatingExpense> expenses;
        if (vendorId != null) {
            FinanceVendor vendor = vendorRepository.findById(vendorId)
                    .orElseThrow(() -> new ResourceNotFoundException("Finance vendor not found with id: " + vendorId));
            if (!vendor.getPropertyId().equals(propertyId)) {
                throw new BusinessValidationException("Vendor does not belong to the target property");
            }
            expenses = expenseRepository.findByPropertyIdAndVendorIdOrderByAccountingDateAscPostedAtAsc(propertyId, vendorId);
        } else {
            expenses = expenseRepository.findByPropertyIdOrderByAccountingDateAscPostedAtAsc(propertyId);
        }

        List<OperatingExpenseResponse> responses = new ArrayList<>(expenses.size());
        for (OperatingExpense e : expenses) {
            responses.add(mapToResponse(e));
        }
        return responses;
    }

    private void validatePropertyExpenseTaxPolicy(UUID propertyId) {
        record PropertyTaxSettings(Boolean isTaxEnabled, String taxIdNumber, String expenseTaxPolicy) {}
        PropertyTaxSettings settings = jdbcTemplate.query(
                "SELECT is_tax_enabled, tax_id_number, expense_tax_policy FROM property_financial_settings WHERE property_id = ?",
                rs -> rs.next()
                        ? new PropertyTaxSettings(
                                rs.getBoolean("is_tax_enabled"),
                                rs.getString("tax_id_number"),
                                rs.getString("expense_tax_policy"))
                        : new PropertyTaxSettings(false, null, "UNVERIFIED"),
                propertyId
        );
        if (!"GROSS_EXPENSE_ONLY".equals(settings.expenseTaxPolicy())) {
            throw new BusinessValidationException("Operating expenses cannot be posted: property expense tax policy is '"
                    + settings.expenseTaxPolicy() + "', which requires explicit verification or input GST splitting (V20 requires verified 'GROSS_EXPENSE_ONLY')");
        }
        if (Boolean.TRUE.equals(settings.isTaxEnabled()) || (settings.taxIdNumber() != null && !settings.taxIdNumber().isBlank())) {
            throw new BusinessValidationException("Tax calculation is enabled or property has a registered tax ID, but no automated GST input-tax-credit engine is configured in V20");
        }
    }

    private record ClassificationResult(String decision, String rationale) {}

    private ClassificationResult classifyOperatingExpense(
            OperatingExpenseCreateRequest request,
            String description
    ) {
        String rationale = trimToNull(request.getClassificationRationale(), 500);
        if (CAPITAL_ASSET_KEYWORD_PATTERN.matcher(description).find()) {
            if (ASSET_ACQUISITION_VERB_PATTERN.matcher(description).find()) {
                throw new BusinessValidationException("Potential capitalizable asset acquisition detected in description ('"
                        + description + "'). Fixed-asset purchases (ACs, furniture, appliances, computers) cannot be recorded as operating expenses; a fixed-asset register workflow is required.");
            }
            if (!Boolean.TRUE.equals(request.getNonCapitalExpenseConfirmed()) || rationale == null) {
                throw new BusinessValidationException("Ambiguous asset-related expense detected in description ('"
                        + description + "'). Explicit non-capitalization authorization (nonCapitalExpenseConfirmed=true) and classificationRationale are required to record this as an operating repair or consumable.");
            }
            return new ClassificationResult("AUTHORIZED_NON_CAPITAL_REPAIR_OR_CONSUMABLE", rationale);
        }
        return new ClassificationResult("STANDARD_OPERATING_EXPENSE", rationale);
    }

    private String resolveCreditAccountCode(ExpensePaymentType paymentType) {
        return switch (paymentType) {
            case CASH_PAID -> CASH_ACCOUNT_CODE;
            case BANK_PAID -> BANK_ACCOUNT_CODE;
            case VENDOR_BILL_UNPAID -> ACCOUNTS_PAYABLE_CODE;
        };
    }

    private OperatingExpenseResponse mapToResponse(OperatingExpense e) {
        String vendorName = null;
        if (e.getVendorId() != null) {
            vendorName = vendorRepository.findById(e.getVendorId())
                    .map(FinanceVendor::getVendorName)
                    .orElse("UNKNOWN");
        }
        String expenseAccountCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, e.getExpenseAccountId()
        );
        String creditCode = jdbcTemplate.queryForObject(
                "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, e.getCreditAccountId()
        );
        String journalNumber = jdbcTemplate.queryForObject(
                "SELECT entry_number FROM finance_journal_entries WHERE id = ?", String.class, e.getJournalEntryId()
        );
        return expenseMapper.toExpenseResponse(e, vendorName, expenseAccountCode, creditCode, journalNumber);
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

    private UUID findPostingAccount(UUID propertyId, String accountCode, String requiredAccountType) {
        String sql = """
                SELECT id, account_type FROM finance_accounts
                WHERE property_id = ? AND account_code = ?
                  AND is_active = TRUE AND is_allow_posting = TRUE;
                """;
        List<Map<String, Object>> accounts = jdbcTemplate.queryForList(sql, propertyId, accountCode);
        if (accounts.isEmpty()) {
            throw new BusinessValidationException("Active posting account " + accountCode + " not found for property " + propertyId);
        }
        if (requiredAccountType != null && !requiredAccountType.equals(accounts.get(0).get("account_type"))) {
            throw new BusinessValidationException("Account " + accountCode + " is not of expected type " + requiredAccountType);
        }
        return (UUID) accounts.get(0).get("id");
    }

    private void insertJournalEntryDraft(
            UUID journalEntryId, UUID propertyId, UUID periodId, String entryNumber,
            LocalDate expenseDate, LocalDate accountingDate, String currency,
            String idempotencyKey, UUID expenseId, String expenseNumber,
            OperatingExpenseCategory category, String description, String actor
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
        String jeDescription = "Operating Expense [" + category.name() + "] - " + description;
        if (jeDescription.length() > 255) {
            jeDescription = jeDescription.substring(0, 255);
        }
        jdbcTemplate.update(
                sql,
                journalEntryId, propertyId, periodId, entryNumber,
                Date.valueOf(expenseDate), Date.valueOf(accountingDate),
                currency, jeDescription, expenseNumber, JOURNAL_SOURCE_TYPE, expenseId,
                idempotencyKey, actor
        );
    }

    private void insertJournalLines(
            UUID propertyId, UUID journalEntryId, UUID expenseAccountId, UUID creditAccountId,
            BigDecimal amount, String expenseNumber, ExpensePaymentType paymentType, FinanceVendor vendor
    ) {
        String lineSql = """
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, account_id,
                    line_number, debit_amount, credit_amount, description,
                    reservation_id, guest_id, entity_type, entity_id
                ) VALUES (
                    gen_random_uuid(), ?, ?, ?,
                    ?, ?, ?, ?,
                    NULL, NULL, ?, ?
                );
                """;

        String entityType = vendor != null ? "FINANCE_VENDOR" : "OPERATING_EXPENSE";
        UUID entityId = vendor != null ? vendor.getId() : null;

        // Line 1: Debit Operating Expense (5xxx)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, expenseAccountId,
                1, amount, BigDecimal.ZERO, "Expense Recognition - " + expenseNumber,
                entityType, entityId
        );

        // Line 2: Credit Cash (1010), Bank (1020), or Accounts Payable (2010)
        String creditDesc = switch (paymentType) {
            case CASH_PAID -> "Cash Paid - " + expenseNumber;
            case BANK_PAID -> "Bank Paid - " + expenseNumber;
            case VENDOR_BILL_UNPAID -> "Vendor Payable Recognized - " + expenseNumber;
        };
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, creditAccountId,
                2, BigDecimal.ZERO, amount, creditDesc,
                entityType, entityId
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
