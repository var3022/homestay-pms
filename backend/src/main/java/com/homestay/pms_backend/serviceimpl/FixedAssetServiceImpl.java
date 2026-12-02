package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetLocationUpdateRequest;
import com.homestay.pms_backend.dto.request.PropertyAssetPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetResponse;
import com.homestay.pms_backend.dto.response.PropertyAssetPolicyResponse;
import com.homestay.pms_backend.entity.FinanceVendor;
import com.homestay.pms_backend.entity.FixedAsset;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.PropertyAssetPolicy;
import com.homestay.pms_backend.enums.AssetCapitalizationStatus;
import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.AssetTaxBasisStatus;
import com.homestay.pms_backend.enums.FixedAssetAcquisitionMethod;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import com.homestay.pms_backend.enums.FixedAssetOperationalStatus;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.FixedAssetMapper;
import com.homestay.pms_backend.repository.FinanceVendorRepository;
import com.homestay.pms_backend.repository.FixedAssetRepository;
import com.homestay.pms_backend.repository.PropertyAssetPolicyRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.service.FixedAssetService;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class FixedAssetServiceImpl implements FixedAssetService {

    private static final Logger log = LoggerFactory.getLogger(FixedAssetServiceImpl.class);

    public static final String CASH_ACCOUNT_CODE = "1010";
    public static final String BANK_ACCOUNT_CODE = "1020";
    public static final String JOURNAL_SOURCE_TYPE = "FIXED_ASSET_ACQUISITION";

    private final PropertyRepository propertyRepository;
    private final PropertyAssetPolicyRepository policyRepository;
    private final FixedAssetRepository assetRepository;
    private final FinanceVendorRepository vendorRepository;
    private final JdbcTemplate jdbcTemplate;
    private final StaffAuthorizationService staffAuthorizationService;
    private final IdempotencyFingerprintService fingerprintService;
    private final IdempotencyService idempotencyService;
    private final FixedAssetMapper mapper;

    @Autowired
    public FixedAssetServiceImpl(
            PropertyRepository propertyRepository,
            PropertyAssetPolicyRepository policyRepository,
            FixedAssetRepository assetRepository,
            FinanceVendorRepository vendorRepository,
            JdbcTemplate jdbcTemplate,
            StaffAuthorizationService staffAuthorizationService,
            IdempotencyFingerprintService fingerprintService,
            IdempotencyService idempotencyService,
            FixedAssetMapper mapper
    ) {
        this.propertyRepository = Objects.requireNonNull(propertyRepository);
        this.policyRepository = Objects.requireNonNull(policyRepository);
        this.assetRepository = Objects.requireNonNull(assetRepository);
        this.vendorRepository = Objects.requireNonNull(vendorRepository);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.staffAuthorizationService = staffAuthorizationService;
        this.fingerprintService = Objects.requireNonNull(fingerprintService);
        this.idempotencyService = idempotencyService;
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    @Transactional
    public PropertyAssetPolicyResponse approveAssetPolicy(
            UUID propertyId,
            String idempotencyKey,
            PropertyAssetPolicyCreateRequest request
    ) {
        return approveAssetPolicyIdempotent(propertyId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<PropertyAssetPolicyResponse> approveAssetPolicyIdempotent(
            UUID propertyId,
            String idempotencyKey,
            PropertyAssetPolicyCreateRequest request
    ) {
        String cleanKey = validateIdempotencyKey(idempotencyKey);
        if (request == null) {
            throw new BusinessValidationException("Asset policy request payload is required");
        }
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        if (request.getCapitalizationStatus() == null) {
            throw new BusinessValidationException("capitalizationStatus is required");
        }
        if (request.getTaxBasisStatus() == null) {
            throw new BusinessValidationException("taxBasisStatus is required");
        }
        if (request.getCapitalizationThresholdAmount() != null
                && request.getCapitalizationThresholdAmount().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessValidationException("capitalizationThresholdAmount cannot be negative");
        }
        String capSummary = requireNonBlank(request.getCapitalizationRuleSummary(), "capitalizationRuleSummary", 2000);
        String repairsPolicy = requireNonBlank(request.getRepairsVsCapitalPolicy(), "repairsVsCapitalPolicy", 2000);
        String inServicePolicy = requireNonBlank(request.getInServiceDatePolicy(), "inServiceDatePolicy", 2000);
        String salvagePolicy = requireNonBlank(request.getSalvageValuePolicy(), "salvageValuePolicy", 2000);
        String policyRef = requireNonBlank(request.getSupportingPolicyReference(), "supportingPolicyReference", 255);
        if (request.getDefaultDepreciationMethod() == null) {
            throw new BusinessValidationException("defaultDepreciationMethod is required");
        }
        if (request.getEffectiveDate() == null) {
            throw new BusinessValidationException("effectiveDate is required");
        }
        if (request.getTaxBasisStatus() == AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED) {
            validatePropertyTaxRegistrationAllowsGrossCapitalization(property.getId());
        }
        Map<String, Integer> usefulLives = validateUsefulLives(request.getCategoryUsefulLivesMonths());

        String fingerprint = fingerprintService.generateAssetPolicyFingerprint(property.getId(), request);

        Optional<PropertyAssetPolicy> durableExisting = policyRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanKey
        );
        if (durableExisting.isPresent()) {
            PropertyAssetPolicy existing = durableExisting.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapper.toPolicyResponse(existing), true, cleanKey);
        }

        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.APPROVE_FIXED_ASSET_POLICY,
                    principalId,
                    cleanKey,
                    fingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                PropertyAssetPolicy existing = policyRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Asset policy not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapper.toPolicyResponse(existing), true, cleanKey);
            }
        }

        // Serialize policy versioning per property
        jdbcTemplate.queryForObject("SELECT id FROM properties WHERE id = ? FOR UPDATE", UUID.class, property.getId());

        Optional<PropertyAssetPolicy> postLockExisting = policyRepository.findByPropertyIdAndIdempotencyKey(
                property.getId(), cleanKey
        );
        if (postLockExisting.isPresent()) {
            PropertyAssetPolicy existing = postLockExisting.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapper.toPolicyResponse(existing), true, cleanKey);
        }

        Integer maxVersion = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(policy_version), 0) FROM property_asset_policies WHERE property_id = ?",
                Integer.class,
                property.getId()
        );
        int nextVersion = (maxVersion != null ? maxVersion : 0) + 1;

        String actor = resolveCurrentActor();
        Instant now = Instant.now();
        PropertyAssetPolicy policy = new PropertyAssetPolicy();
        policy.setId(UUID.randomUUID());
        policy.setPropertyId(property.getId());
        policy.setPolicyVersion(nextVersion);
        policy.setCapitalizationStatus(request.getCapitalizationStatus());
        policy.setTaxBasisStatus(request.getTaxBasisStatus());
        policy.setCapitalizationThresholdAmount(request.getCapitalizationThresholdAmount() != null
                ? request.getCapitalizationThresholdAmount().setScale(2, RoundingMode.HALF_UP)
                : null);
        policy.setCapitalizationRuleSummary(capSummary);
        policy.setRepairsVsCapitalPolicy(repairsPolicy);
        policy.setInServiceDatePolicy(inServicePolicy);
        policy.setSalvageValuePolicy(salvagePolicy);
        policy.setDefaultDepreciationMethod(request.getDefaultDepreciationMethod());
        policy.setCategoryUsefulLivesJson(usefulLives);
        policy.setSupportingPolicyReference(policyRef);
        policy.setEffectiveDate(request.getEffectiveDate());
        policy.setApprovedBy(actor);
        policy.setApprovedAt(now);
        policy.setIdempotencyKey(cleanKey);
        policy.setRequestFingerprint(fingerprint);
        policy.setCreatedAt(now);

        PropertyAssetPolicy saved = policyRepository.saveAndFlush(policy);

        String auditPayload = String.format(
                "{\"policyVersion\":%d,\"capitalizationStatus\":\"%s\",\"taxBasisStatus\":\"%s\",\"effectiveDate\":\"%s\",\"supportingPolicyReference\":\"%s\"}",
                saved.getPolicyVersion(), saved.getCapitalizationStatus(), saved.getTaxBasisStatus(),
                saved.getEffectiveDate(), escapeJson(policyRef)
        );
        insertFinanceAuditEvent(property.getId(), "FIXED_ASSET_POLICY_APPROVED", "PROPERTY_ASSET_POLICY", saved.getId(), auditPayload, actor);

        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), saved.getId(), 201);
        }

        return new IdempotentResult<>(mapper.toPolicyResponse(saved), false, cleanKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PropertyAssetPolicyResponse> listAssetPolicies(UUID propertyId) {
        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }
        return policyRepository.findByPropertyIdOrderByPolicyVersionDesc(propertyId).stream()
                .map(mapper::toPolicyResponse)
                .toList();
    }

    @Override
    @Transactional
    public FixedAssetResponse registerFixedAsset(
            UUID propertyId,
            String idempotencyKey,
            FixedAssetCreateRequest request
    ) {
        return registerFixedAssetIdempotent(propertyId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<FixedAssetResponse> registerFixedAssetIdempotent(
            UUID propertyId,
            String idempotencyKey,
            FixedAssetCreateRequest request
    ) {
        String cleanKey = validateIdempotencyKey(idempotencyKey);
        if (request == null) {
            throw new BusinessValidationException("Fixed asset registration payload is required");
        }
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        String assetName = requireNonBlank(request.getAssetName(), "assetName", 150);
        if (request.getAssetCategory() == null) {
            throw new BusinessValidationException("assetCategory is required");
        }
        String description = requireNonBlank(request.getDescription(), "description", 2000);
        if (request.getAcquisitionMethod() == null) {
            throw new BusinessValidationException("acquisitionMethod is required (CASH_PURCHASE or BANK_PURCHASE)");
        }
        if (request.getAcquisitionCost() == null || request.getAcquisitionCost().compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("acquisitionCost must be strictly greater than 0.00");
        }
        if (request.getAcquisitionCost().stripTrailingZeros().scale() > 2) {
            throw new BusinessValidationException("acquisitionCost must not exceed 2 decimal places");
        }
        BigDecimal cost = request.getAcquisitionCost().setScale(2, RoundingMode.HALF_UP);

        BigDecimal salvage = request.getSalvageValue() != null ? request.getSalvageValue() : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        if (salvage.stripTrailingZeros().scale() > 2) {
            throw new BusinessValidationException("salvageValue must not exceed 2 decimal places");
        }
        salvage = salvage.setScale(2, RoundingMode.HALF_UP);
        if (salvage.compareTo(BigDecimal.ZERO) < 0 || salvage.compareTo(cost) >= 0) {
            throw new BusinessValidationException("salvageValue must be >= 0.00 and strictly less than acquisitionCost");
        }

        String currency = request.getCurrency() != null && !request.getCurrency().trim().isEmpty()
                ? request.getCurrency().trim().toUpperCase(Locale.ROOT)
                : "INR";
        if (!"INR".equals(currency)) {
            throw new BusinessValidationException("Unsupported currency '" + currency + "'. Only INR is supported.");
        }

        String evidenceRef = requireNonBlank(request.getEvidenceReference(), "evidenceReference", 255);
        String locationLabel = trimToNull(request.getLocationLabel(), 120);

        String tz = property.getTimezone() != null && !property.getTimezone().isBlank() ? property.getTimezone() : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));
        LocalDate acquisitionDate = request.getAcquisitionDate() != null ? request.getAcquisitionDate() : propertyToday;
        LocalDate inServiceDate = request.getInServiceDate() != null ? request.getInServiceDate() : acquisitionDate;
        LocalDate accountingDate = request.getAccountingDate() != null ? request.getAccountingDate() : propertyToday;

        if (acquisitionDate.isAfter(propertyToday) || accountingDate.isAfter(propertyToday)) {
            throw new BusinessValidationException("Future-dated fixed asset acquisitions cannot be posted. Property current date is " + propertyToday);
        }
        if (inServiceDate.isBefore(acquisitionDate)) {
            throw new BusinessValidationException("inServiceDate (" + inServiceDate + ") cannot precede acquisitionDate (" + acquisitionDate + ")");
        }
        boolean isSuperAdmin = staffAuthorizationService != null && staffAuthorizationService.isGlobalSuperAdmin();
        if (accountingDate.isBefore(propertyToday) && !isSuperAdmin) {
            throw new BusinessValidationException("Property staff cannot backdate fixed asset acquisitions. Accounting date must match property current date: " + propertyToday);
        }

        String externalRef = trimToNull(request.getExternalReference(), 128);
        String verificationNotes = trimToNull(request.getVerificationNotes(), 500);
        PaymentVerificationMode verificationMode;
        if (request.getAcquisitionMethod() == FixedAssetAcquisitionMethod.CASH_PURCHASE) {
            if (!Boolean.TRUE.equals(request.getCashDisbursementAcknowledged())) {
                throw new BusinessValidationException("Physical cash disbursement acknowledgement is required for CASH_PURCHASE");
            }
            if (verificationNotes == null) {
                throw new BusinessValidationException("Verification notes documenting physical cash disbursement are required for CASH_PURCHASE");
            }
            if (externalRef == null) {
                externalRef = "CASH";
            }
            verificationMode = PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED;
        } else {
            if (externalRef == null) {
                throw new BusinessValidationException("External bank reference (e.g. UTR / NEFT / IMPS ID) is required for BANK_PURCHASE");
            }
            if (!Boolean.TRUE.equals(request.getBankDebitVerified())) {
                throw new BusinessValidationException("Manual bank-debit verification confirmation is required for BANK_PURCHASE");
            }
            if (verificationNotes == null) {
                throw new BusinessValidationException("Manual bank-debit verification evidence notes are required for BANK_PURCHASE");
            }
            verificationMode = PaymentVerificationMode.MANUAL_STAFF_ATTESTATION;
        }

        String fingerprint = fingerprintService.generateFixedAssetFingerprint(property.getId(), request);

        // STEP 1: Durable Financial Idempotency Check
        Optional<FixedAsset> durableExisting = assetRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanKey);
        if (durableExisting.isPresent()) {
            FixedAsset existing = durableExisting.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapper.toAssetResponse(existing), true, cleanKey);
        }

        // STEP 2: HTTP Idempotency Claim
        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.REGISTER_FIXED_ASSET,
                    principalId,
                    cleanKey,
                    fingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                FixedAsset existing = assetRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Fixed asset not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapper.toAssetResponse(existing), true, cleanKey);
            }
        }

        // STEP 3: Fail-Closed Policy & Tax-Basis Gate (latest policy effective on or before accountingDate)
        PropertyAssetPolicy activePolicy = policyRepository
                .findTopByPropertyIdAndEffectiveDateLessThanEqualOrderByPolicyVersionDesc(property.getId(), accountingDate)
                .orElseThrow(() -> new BusinessValidationException(
                        "Fixed asset acquisition blocked: property has no applicable capitalization policy on or before "
                                + accountingDate + " (current state: UNVERIFIED)"));

        if (activePolicy.getCapitalizationStatus() != AssetCapitalizationStatus.APPROVED) {
            throw new BusinessValidationException(
                    "Fixed asset acquisition blocked: property capitalization policy status is " + activePolicy.getCapitalizationStatus());
        }
        if (activePolicy.getTaxBasisStatus() != AssetTaxBasisStatus.GROSS_CAPITALIZATION_APPROVED) {
            throw new BusinessValidationException(
                    "Fixed asset acquisition blocked: property asset tax-basis status is " + activePolicy.getTaxBasisStatus()
                            + " (GROSS_CAPITALIZATION_APPROVED is required)");
        }
        validatePropertyTaxRegistrationAllowsGrossCapitalization(property.getId());
        if (activePolicy.getCapitalizationThresholdAmount() != null
                && cost.compareTo(activePolicy.getCapitalizationThresholdAmount()) < 0) {
            throw new BusinessValidationException(
                    "Acquisition cost (" + cost + ") is below approved property capitalization threshold ("
                            + activePolicy.getCapitalizationThresholdAmount() + ")");
        }

        Integer policyUsefulLife = activePolicy.getCategoryUsefulLivesJson().get(request.getAssetCategory().name());
        if (policyUsefulLife == null || policyUsefulLife <= 0) {
            throw new BusinessValidationException("Approved usefulLifeMonths (> 0) is required for category " + request.getAssetCategory());
        }
        if (request.getUsefulLifeMonths() != null && !request.getUsefulLifeMonths().equals(policyUsefulLife)) {
            throw new BusinessValidationException("Requested usefulLifeMonths (" + request.getUsefulLifeMonths()
                    + ") does not match approved policy useful life (" + policyUsefulLife + ") for category " + request.getAssetCategory());
        }
        Integer usefulLifeMonths = policyUsefulLife;

        if (request.getDepreciationMethod() != null
                && request.getDepreciationMethod() != activePolicy.getDefaultDepreciationMethod()) {
            throw new BusinessValidationException("Requested depreciationMethod (" + request.getDepreciationMethod()
                    + ") does not match approved policy method (" + activePolicy.getDefaultDepreciationMethod() + ")");
        }
        AssetDepreciationMethod depreciationMethod = activePolicy.getDefaultDepreciationMethod();

        // STEP 4: Bank Reference Duplicate Check
        if (request.getAcquisitionMethod() == FixedAssetAcquisitionMethod.BANK_PURCHASE) {
            Integer dupCount = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM fixed_assets WHERE property_id = ? AND acquisition_method = 'BANK_PURCHASE' AND status = 'POSTED' AND LOWER(TRIM(external_reference)) = LOWER(TRIM(?))",
                    Integer.class,
                    property.getId(),
                    externalRef
            );
            if (dupCount != null && dupCount > 0) {
                throw new BusinessValidationException("Bank payment reference '" + externalRef + "' has already been used for a posted fixed asset in this property.");
            }
        }

        // STEP 5: Validate Vendor & Room Property Scoping
        if (request.getVendorId() != null) {
            FinanceVendor vendor = vendorRepository.findById(request.getVendorId())
                    .orElseThrow(() -> new BusinessValidationException("Vendor not found with id: " + request.getVendorId()));
            if (!vendor.getPropertyId().equals(property.getId())) {
                throw new BusinessValidationException("Vendor does not belong to the target property");
            }
        }
        if (request.getRoomId() != null) {
            validateRoomBelongsToProperty(property.getId(), request.getRoomId());
        }

        // STEP 6: Accounting Period & Lock Date Validation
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

        // STEP 7: Server-Side Account Resolution (category -> 1510/1520/1530, method -> 1010/1020)
        UUID assetAccountId = findPostingAccount(property.getId(), request.getAssetCategory().getAccountCode());
        String paymentAccountCode = request.getAcquisitionMethod() == FixedAssetAcquisitionMethod.CASH_PURCHASE
                ? CASH_ACCOUNT_CODE
                : BANK_ACCOUNT_CODE;
        UUID paymentAccountId = findPostingAccount(property.getId(), paymentAccountCode);

        String actor = resolveCurrentActor();
        UUID assetId = UUID.randomUUID();
        UUID journalEntryId = UUID.randomUUID();

        Long nextAssetSeq = assetRepository.getNextAssetSequenceValue();
        String assetCode = "FA-" + property.getCode() + "-" + nextAssetSeq;

        Long nextJournalSeq = assetRepository.getNextJournalSequenceValue();
        String journalEntryNumber = "JRN-" + property.getCode() + "-" + nextJournalSeq;

        // STEP 8: Create & Post V7 Double-Entry Journal (Dr 15xx / Cr 1010 or 1020)
        String journalDescription = String.format("Fixed asset acquisition (%s): %s [%s]",
                request.getAcquisitionMethod(), assetName, assetCode);

        jdbcTemplate.update("""
                INSERT INTO finance_journal_entries (
                    id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date,
                    entry_type, status, currency, description, source_type, source_id, total_amount, created_by
                ) VALUES (?, ?, ?, ?, ?, ?, 'STANDARD', 'DRAFT', ?, ?, ?, ?, 0.00, ?)
                """,
                journalEntryId, property.getId(), journalEntryNumber, periodId,
                Date.valueOf(acquisitionDate), Date.valueOf(accountingDate),
                currency, journalDescription, JOURNAL_SOURCE_TYPE, assetId, actor
        );

        jdbcTemplate.update("""
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount, description
                ) VALUES (?, ?, ?, 1, ?, ?, 0.00, ?)
                """,
                UUID.randomUUID(), property.getId(), journalEntryId, assetAccountId, cost,
                "Capitalize fixed asset " + assetCode + " (" + request.getAssetCategory() + ")"
        );

        jdbcTemplate.update("""
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount, description
                ) VALUES (?, ?, ?, 2, ?, 0.00, ?, ?)
                """,
                UUID.randomUUID(), property.getId(), journalEntryId, paymentAccountId, cost,
                "Disbursement via " + request.getAcquisitionMethod() + (externalRef != null ? " (Ref: " + externalRef + ")" : "")
        );

        executePostJournalEntry(journalEntryId, actor);

        // STEP 9: Persist Fixed Asset Register Entry
        Instant now = Instant.now();
        FixedAsset asset = new FixedAsset();
        asset.setId(assetId);
        asset.setPropertyId(property.getId());
        asset.setAssetCode(assetCode);
        asset.setAssetName(assetName);
        asset.setAssetCategory(request.getAssetCategory());
        asset.setDescription(description);
        asset.setAcquisitionMethod(request.getAcquisitionMethod());
        asset.setAcquisitionDate(acquisitionDate);
        asset.setInServiceDate(inServiceDate);
        asset.setAccountingDate(accountingDate);
        asset.setAcquisitionCost(cost);
        asset.setSalvageValue(salvage);
        asset.setUsefulLifeMonths(usefulLifeMonths);
        asset.setDepreciationMethod(depreciationMethod);
        asset.setCurrency(currency);
        asset.setVendorId(request.getVendorId());
        asset.setPolicyId(activePolicy.getId());
        asset.setPolicyVersion(activePolicy.getPolicyVersion());
        asset.setAssetAccountId(assetAccountId);
        asset.setPaymentAccountId(paymentAccountId);
        asset.setJournalEntryId(journalEntryId);
        asset.setStatus("POSTED");
        asset.setVerificationMode(verificationMode);
        asset.setExternalReference(externalRef);
        asset.setEvidenceReference(evidenceRef);
        asset.setVerificationNotes(verificationNotes);
        asset.setVerifiedAt(now);
        asset.setVerifiedBy(actor);
        asset.setPostedAt(now);
        asset.setCreatedAt(now);
        asset.setCreatedBy(actor);
        asset.setRoomId(request.getRoomId());
        asset.setLocationLabel(locationLabel);
        asset.setOperationalStatus(FixedAssetOperationalStatus.IN_SERVICE);
        asset.setIdempotencyKey(cleanKey);
        asset.setRequestFingerprint(fingerprint);

        FixedAsset saved;
        try {
            saved = assetRepository.saveAndFlush(asset);
        } catch (DataIntegrityViolationException dive) {
            Optional<FixedAsset> concurrentOpt = assetRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanKey);
            if (concurrentOpt.isPresent()) {
                FixedAsset winner = concurrentOpt.get();
                if (!winner.getRequestFingerprint().equals(fingerprint)) {
                    throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
                }
                return new IdempotentResult<>(mapper.toAssetResponse(winner), true, cleanKey);
            }
            if (request.getAcquisitionMethod() == FixedAssetAcquisitionMethod.BANK_PURCHASE
                    && dive.getMessage() != null
                    && dive.getMessage().contains("uq_fixed_asset_bank_ext_ref")) {
                throw new BusinessValidationException("Bank payment reference '" + externalRef + "' has already been used for a posted fixed asset in this property.");
            }
            throw dive;
        }

        String auditPayload = String.format(
                "{\"assetCode\":\"%s\",\"category\":\"%s\",\"acquisitionMethod\":\"%s\",\"acquisitionCost\":%s,\"policyVersion\":%d,\"journalEntryNumber\":\"%s\"}",
                assetCode, request.getAssetCategory(), request.getAcquisitionMethod(), cost, activePolicy.getPolicyVersion(), journalEntryNumber
        );
        insertFinanceAuditEvent(property.getId(), "FIXED_ASSET_REGISTERED", "FIXED_ASSET", saved.getId(), auditPayload, actor);

        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), saved.getId(), 201);
        }

        return new IdempotentResult<>(mapper.toAssetResponse(saved), false, cleanKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FixedAssetResponse> listFixedAssets(UUID propertyId) {
        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }
        return assetRepository.findByPropertyIdOrderByPostedAtDesc(propertyId).stream()
                .map(mapper::toAssetResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public FixedAssetResponse getFixedAsset(UUID propertyId, UUID assetId) {
        FixedAsset asset = assetRepository.findByIdAndPropertyId(assetId, propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Fixed asset not found with id: " + assetId));
        return mapper.toAssetResponse(asset);
    }

    @Override
    @Transactional
    public FixedAssetResponse updateFixedAssetLocation(
            UUID propertyId,
            UUID assetId,
            FixedAssetLocationUpdateRequest request
    ) {
        if (request == null) {
            throw new BusinessValidationException("Location update payload is required");
        }
        FixedAsset asset = assetRepository.findByIdAndPropertyId(assetId, propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Fixed asset not found with id: " + assetId));

        if (request.getRoomId() != null) {
            validateRoomBelongsToProperty(propertyId, request.getRoomId());
        }

        String oldName = asset.getAssetName();
        String oldDesc = asset.getDescription();
        UUID oldRoomId = asset.getRoomId();
        String oldLocation = asset.getLocationLabel();
        FixedAssetOperationalStatus oldStatus = asset.getOperationalStatus();

        String newName = request.getAssetName() != null
                ? requireNonBlank(request.getAssetName(), "assetName", 150)
                : oldName;
        String newDesc = request.getDescription() != null
                ? requireNonBlank(request.getDescription(), "description", 2000)
                : oldDesc;
        UUID newRoomId = request.getRoomId();
        String newLocation = trimToNull(request.getLocationLabel(), 120);
        FixedAssetOperationalStatus newStatus = request.getOperationalStatus() != null
                ? request.getOperationalStatus()
                : oldStatus;

        jdbcTemplate.update("""
                UPDATE fixed_assets
                SET asset_name = ?,
                    description = ?,
                    room_id = ?,
                    location_label = ?,
                    operational_status = ?
                WHERE id = ? AND property_id = ?
                """,
                newName, newDesc, newRoomId, newLocation, newStatus.name(), asset.getId(), propertyId
        );

        String actor = resolveCurrentActor();
        String auditPayload = String.format(
                "{\"assetCode\":\"%s\",\"old\":{\"assetName\":\"%s\",\"description\":\"%s\",\"roomId\":\"%s\",\"locationLabel\":\"%s\",\"operationalStatus\":\"%s\"},\"new\":{\"assetName\":\"%s\",\"description\":\"%s\",\"roomId\":\"%s\",\"locationLabel\":\"%s\",\"operationalStatus\":\"%s\"}}",
                asset.getAssetCode(),
                escapeJson(oldName), escapeJson(oldDesc), oldRoomId, escapeJson(oldLocation), oldStatus,
                escapeJson(newName), escapeJson(newDesc), newRoomId, escapeJson(newLocation), newStatus
        );
        insertFinanceAuditEvent(propertyId, "FIXED_ASSET_OPERATIONAL_UPDATED", "FIXED_ASSET", asset.getId(), auditPayload, actor);

        FixedAssetResponse response = mapper.toAssetResponse(asset);
        response.setAssetName(newName);
        response.setDescription(newDesc);
        response.setRoomId(newRoomId);
        response.setLocationLabel(newLocation);
        response.setOperationalStatus(newStatus);
        return response;
    }

    private void validatePropertyTaxRegistrationAllowsGrossCapitalization(UUID propertyId) {
        record PropertyTaxRegistration(Boolean isTaxEnabled, String taxIdNumber) {}
        PropertyTaxRegistration reg = jdbcTemplate.query(
                "SELECT is_tax_enabled, tax_id_number FROM property_financial_settings WHERE property_id = ?",
                rs -> rs.next()
                        ? new PropertyTaxRegistration(rs.getBoolean("is_tax_enabled"), rs.getString("tax_id_number"))
                        : new PropertyTaxRegistration(false, null),
                propertyId
        );
        if (Boolean.TRUE.equals(reg.isTaxEnabled()) || (reg.taxIdNumber() != null && !reg.taxIdNumber().isBlank())) {
            throw new BusinessValidationException(
                    "Tax calculation is enabled or property has a registered tax ID; GROSS_CAPITALIZATION_APPROVED cannot be used without an input-tax-credit split workflow");
        }
    }

    private Map<String, Integer> validateUsefulLives(Map<FixedAssetCategory, Integer> input) {
        if (input == null || input.isEmpty()) {
            throw new BusinessValidationException("categoryUsefulLivesMonths is required");
        }
        Map<String, Integer> normalized = new LinkedHashMap<>();
        for (FixedAssetCategory category : FixedAssetCategory.values()) {
            Integer months = input.get(category);
            if (months == null || months <= 0) {
                throw new BusinessValidationException("Positive useful life in months is required for category " + category.name());
            }
            normalized.put(category.name(), months);
        }
        return normalized;
    }

    private void validateRoomBelongsToProperty(UUID propertyId, UUID roomId) {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM rooms WHERE id = ? AND property_id = ?",
                Integer.class,
                roomId,
                propertyId
        );
        if (count == null || count == 0) {
            throw new BusinessValidationException("Room " + roomId + " does not belong to property " + propertyId);
        }
    }

    private UUID findOpenAccountingPeriod(UUID propertyId, LocalDate accountingDate) {
        List<UUID> periods = jdbcTemplate.queryForList("""
                SELECT id FROM finance_accounting_periods
                WHERE property_id = ?
                  AND status = 'OPEN'
                  AND ? BETWEEN start_date AND end_date
                ORDER BY start_date DESC
                LIMIT 1
                """, UUID.class, propertyId, Date.valueOf(accountingDate));
        if (periods.isEmpty()) {
            throw new BusinessValidationException("No OPEN accounting period found for property on accounting date " + accountingDate);
        }
        return periods.get(0);
    }

    private UUID findPostingAccount(UUID propertyId, String accountCode) {
        List<UUID> accounts = jdbcTemplate.queryForList("""
                SELECT id FROM finance_accounts
                WHERE property_id = ?
                  AND account_code = ?
                  AND is_active = TRUE
                  AND is_allow_posting = TRUE
                LIMIT 1
                """, UUID.class, propertyId, accountCode);
        if (accounts.isEmpty()) {
            throw new BusinessValidationException("Active posting account " + accountCode + " not found for property");
        }
        return accounts.get(0);
    }

    private void executePostJournalEntry(UUID journalEntryId, String actor) {
        try {
            jdbcTemplate.execute((java.sql.Connection conn) -> {
                try (java.sql.PreparedStatement ps = conn.prepareStatement("SELECT fn_post_journal_entry(?, ?)")) {
                    ps.setObject(1, journalEntryId);
                    ps.setString(2, actor);
                    ps.execute();
                }
                return null;
            });
        } catch (DataAccessException dae) {
            String msg = dae.getMostSpecificCause() != null ? dae.getMostSpecificCause().getMessage() : dae.getMessage();
            throw new BusinessValidationException("Journal posting failed: " + msg);
        }
    }

    private void insertFinanceAuditEvent(
            UUID propertyId,
            String eventType,
            String aggregateType,
            UUID aggregateId,
            String payloadJson,
            String performedBy
    ) {
        jdbcTemplate.update("""
                INSERT INTO finance_audit_events (
                    property_id, event_type, aggregate_type, aggregate_id, payload, performed_by
                ) VALUES (?, ?, ?, ?, ?::jsonb, ?)
                """,
                propertyId, eventType, aggregateType, aggregateId, payloadJson, performedBy
        );
    }

    private String validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required");
        }
        String clean = idempotencyKey.trim();
        if (clean.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters");
        }
        return clean;
    }

    private String requireNonBlank(String value, String fieldName, int maxLength) {
        String trimmed = trimToNull(value, maxLength);
        if (trimmed == null) {
            throw new BusinessValidationException(fieldName + " is required and must not be blank");
        }
        return trimmed;
    }

    private String trimToNull(String value, int maxLength) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    private String resolveCurrentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            throw new BusinessValidationException("Authenticated staff actor is required for fixed-asset operations");
        }
        return auth.getName();
    }

    private String escapeJson(String input) {
        if (input == null) {
            return "";
        }
        return input.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
