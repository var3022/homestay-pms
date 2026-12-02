package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetDepreciationCreateRequest;
import com.homestay.pms_backend.dto.request.PropertyDepreciationPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetDepreciationEntryResponse;
import com.homestay.pms_backend.dto.response.FixedAssetFinancialSummaryResponse;
import com.homestay.pms_backend.dto.response.PropertyDepreciationPolicyResponse;
import com.homestay.pms_backend.entity.FixedAsset;
import com.homestay.pms_backend.entity.FixedAssetDepreciationEntry;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.PropertyDepreciationPolicy;
import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.DepreciationPolicyStatus;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.IdleAssetDepreciationTreatment;
import com.homestay.pms_backend.enums.PartialMonthConvention;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.FixedAssetDepreciationMapper;
import com.homestay.pms_backend.repository.FixedAssetDepreciationEntryRepository;
import com.homestay.pms_backend.repository.FixedAssetRepository;
import com.homestay.pms_backend.repository.PropertyDepreciationPolicyRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.FixedAssetDepreciationService;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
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
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

@Service
public class FixedAssetDepreciationServiceImpl implements FixedAssetDepreciationService {

    public static final String DEPRECIATION_EXPENSE_ACCOUNT_CODE = "5400";
    public static final String ACCUMULATED_DEPRECIATION_ACCOUNT_CODE = "1590";
    public static final String JOURNAL_SOURCE_TYPE = "FIXED_ASSET_DEPRECIATION";

    private final PropertyRepository propertyRepository;
    private final PropertyDepreciationPolicyRepository policyRepository;
    private final FixedAssetRepository assetRepository;
    private final FixedAssetDepreciationEntryRepository entryRepository;
    private final JdbcTemplate jdbcTemplate;
    private final IdempotencyFingerprintService fingerprintService;
    private final IdempotencyService idempotencyService;
    private final FixedAssetDepreciationMapper mapper;

    @Autowired
    public FixedAssetDepreciationServiceImpl(
            PropertyRepository propertyRepository,
            PropertyDepreciationPolicyRepository policyRepository,
            FixedAssetRepository assetRepository,
            FixedAssetDepreciationEntryRepository entryRepository,
            JdbcTemplate jdbcTemplate,
            IdempotencyFingerprintService fingerprintService,
            IdempotencyService idempotencyService,
            FixedAssetDepreciationMapper mapper
    ) {
        this.propertyRepository = Objects.requireNonNull(propertyRepository);
        this.policyRepository = Objects.requireNonNull(policyRepository);
        this.assetRepository = Objects.requireNonNull(assetRepository);
        this.entryRepository = Objects.requireNonNull(entryRepository);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
        this.fingerprintService = Objects.requireNonNull(fingerprintService);
        this.idempotencyService = idempotencyService;
        this.mapper = Objects.requireNonNull(mapper);
    }

    @Override
    @Transactional
    public PropertyDepreciationPolicyResponse approveDepreciationPolicy(
            UUID propertyId,
            String idempotencyKey,
            PropertyDepreciationPolicyCreateRequest request
    ) {
        return approveDepreciationPolicyIdempotent(propertyId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<PropertyDepreciationPolicyResponse> approveDepreciationPolicyIdempotent(
            UUID propertyId,
            String idempotencyKey,
            PropertyDepreciationPolicyCreateRequest request
    ) {
        String cleanKey = validateIdempotencyKey(idempotencyKey);
        if (request == null) {
            throw new BusinessValidationException("Depreciation policy payload is required");
        }
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        if (request.getStatus() == null) {
            throw new BusinessValidationException("status is required");
        }
        if (request.getPartialMonthConvention() == null) {
            throw new BusinessValidationException("partialMonthConvention is required");
        }
        IdleAssetDepreciationTreatment idleTreatment = request.getIdleAssetTreatment() != null
                ? request.getIdleAssetTreatment()
                : IdleAssetDepreciationTreatment.CONTINUE_DEPRECIATION;
        if (request.getEffectiveDate() == null) {
            throw new BusinessValidationException("effectiveDate is required");
        }
        String policyRef = requireNonBlank(request.getSupportingPolicyReference(), "supportingPolicyReference", 255);
        String rationale = requireNonBlank(request.getApprovalRationale(), "approvalRationale", 2000);

        String fingerprint = fingerprintService.generateDepreciationPolicyFingerprint(property.getId(), request);

        Optional<PropertyDepreciationPolicy> durableExisting =
                policyRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanKey);
        if (durableExisting.isPresent()) {
            PropertyDepreciationPolicy existing = durableExisting.get();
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
                    IdempotencyOperation.APPROVE_DEPRECIATION_POLICY,
                    principalId,
                    cleanKey,
                    fingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                PropertyDepreciationPolicy existing = policyRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Depreciation policy not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapper.toPolicyResponse(existing), true, cleanKey);
            }
        }

        jdbcTemplate.queryForObject("SELECT id FROM properties WHERE id = ? FOR UPDATE", UUID.class, property.getId());

        Optional<PropertyDepreciationPolicy> postLockExisting =
                policyRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanKey);
        if (postLockExisting.isPresent()) {
            PropertyDepreciationPolicy existing = postLockExisting.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapper.toPolicyResponse(existing), true, cleanKey);
        }

        Integer maxVersion = jdbcTemplate.queryForObject(
                "SELECT COALESCE(MAX(policy_version), 0) FROM property_depreciation_policies WHERE property_id = ?",
                Integer.class,
                property.getId()
        );
        int nextVersion = (maxVersion != null ? maxVersion : 0) + 1;

        String actor = resolveCurrentActor();
        Instant now = Instant.now();
        PropertyDepreciationPolicy policy = new PropertyDepreciationPolicy();
        policy.setId(UUID.randomUUID());
        policy.setPropertyId(property.getId());
        policy.setPolicyVersion(nextVersion);
        policy.setStatus(request.getStatus());
        policy.setPartialMonthConvention(request.getPartialMonthConvention());
        policy.setIdleAssetTreatment(idleTreatment);
        policy.setEffectiveDate(request.getEffectiveDate());
        policy.setSupportingPolicyReference(policyRef);
        policy.setApprovalRationale(rationale);
        policy.setApprovedBy(actor);
        policy.setApprovedAt(now);
        policy.setIdempotencyKey(cleanKey);
        policy.setRequestFingerprint(fingerprint);
        policy.setCreatedAt(now);

        PropertyDepreciationPolicy saved = policyRepository.saveAndFlush(policy);

        String auditPayload = String.format(
                "{\"policyVersion\":%d,\"status\":\"%s\",\"partialMonthConvention\":\"%s\",\"idleAssetTreatment\":\"%s\",\"effectiveDate\":\"%s\",\"supportingPolicyReference\":\"%s\"}",
                saved.getPolicyVersion(), saved.getStatus(), saved.getPartialMonthConvention(),
                saved.getIdleAssetTreatment(), saved.getEffectiveDate(), escapeJson(policyRef)
        );
        insertFinanceAuditEvent(property.getId(), "DEPRECIATION_POLICY_APPROVED", "PROPERTY_DEPRECIATION_POLICY", saved.getId(), auditPayload, actor);

        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), saved.getId(), 201);
        }

        return new IdempotentResult<>(mapper.toPolicyResponse(saved), false, cleanKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PropertyDepreciationPolicyResponse> listDepreciationPolicies(UUID propertyId) {
        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }
        return policyRepository.findByPropertyIdOrderByPolicyVersionDesc(propertyId).stream()
                .map(mapper::toPolicyResponse)
                .toList();
    }

    @Override
    @Transactional
    public FixedAssetDepreciationEntryResponse postMonthlyDepreciation(
            UUID propertyId,
            UUID assetId,
            String idempotencyKey,
            FixedAssetDepreciationCreateRequest request
    ) {
        return postMonthlyDepreciationIdempotent(propertyId, assetId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<FixedAssetDepreciationEntryResponse> postMonthlyDepreciationIdempotent(
            UUID propertyId,
            UUID assetId,
            String idempotencyKey,
            FixedAssetDepreciationCreateRequest request
    ) {
        String cleanKey = validateIdempotencyKey(idempotencyKey);
        if (request == null || request.getDepreciationMonth() == null) {
            throw new BusinessValidationException("depreciationMonth is required");
        }
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        LocalDate depreciationMonth = request.getDepreciationMonth().withDayOfMonth(1);
        LocalDate monthEnd = depreciationMonth.withDayOfMonth(depreciationMonth.lengthOfMonth());

        String tz = property.getTimezone() != null && !property.getTimezone().isBlank() ? property.getTimezone() : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));

        if (!monthEnd.isBefore(propertyToday)) {
            throw new BusinessValidationException(
                    "Depreciation can only be posted for completed calendar months (month " + depreciationMonth
                            + " ends on " + monthEnd + ", property current date is " + propertyToday + ")");
        }

        LocalDate accountingDate = request.getAccountingDate() != null ? request.getAccountingDate() : monthEnd;
        if (accountingDate.isAfter(propertyToday)) {
            throw new BusinessValidationException("Future-dated depreciation cannot be posted. Property current date is " + propertyToday);
        }
        if (accountingDate.isBefore(monthEnd)) {
            throw new BusinessValidationException("accountingDate (" + accountingDate + ") cannot precede month end (" + monthEnd + ")");
        }

        String fingerprint = fingerprintService.generateFixedAssetDepreciationFingerprint(property.getId(), assetId, request);

        // STEP 1: Durable Financial Idempotency Check
        Optional<FixedAssetDepreciationEntry> durableExisting =
                entryRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanKey);
        if (durableExisting.isPresent()) {
            FixedAssetDepreciationEntry existing = durableExisting.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapper.toEntryResponse(existing), true, cleanKey);
        }

        // STEP 2: HTTP Idempotency Claim
        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.POST_FIXED_ASSET_DEPRECIATION,
                    principalId,
                    cleanKey,
                    fingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                FixedAssetDepreciationEntry existing = entryRepository.findById(replay.resourceId())
                        .orElseThrow(() -> new ResourceNotFoundException("Depreciation entry not found with id: " + replay.resourceId()));
                return new IdempotentResult<>(mapper.toEntryResponse(existing), true, cleanKey);
            }
        }

        // STEP 3: Validate Asset Ownership & Lock Parent fixed_assets Row FOR UPDATE
        FixedAsset asset = assetRepository.findByIdAndPropertyId(assetId, property.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Fixed asset not found with id: " + assetId));

        jdbcTemplate.queryForObject(
                "SELECT fn_lock_fixed_asset_for_depreciation(?, ?)",
                UUID.class,
                property.getId(),
                asset.getId()
        );

        // Re-check durable idempotency post-lock
        Optional<FixedAssetDepreciationEntry> postLockExisting =
                entryRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanKey);
        if (postLockExisting.isPresent()) {
            FixedAssetDepreciationEntry existing = postLockExisting.get();
            if (!existing.getRequestFingerprint().equals(fingerprint)) {
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            return new IdempotentResult<>(mapper.toEntryResponse(existing), true, cleanKey);
        }

        if (entryRepository.findByPropertyIdAndFixedAssetIdAndDepreciationMonth(property.getId(), asset.getId(), depreciationMonth).isPresent()) {
            throw new BusinessValidationException("Depreciation for month " + depreciationMonth + " is already posted for asset " + asset.getAssetCode());
        }

        if (!"POSTED".equals(asset.getStatus())) {
            throw new BusinessValidationException("Depreciation requires a POSTED fixed asset");
        }
        if (asset.getDepreciationMethod() != AssetDepreciationMethod.STRAIGHT_LINE) {
            throw new BusinessValidationException("Unsupported depreciation method '" + asset.getDepreciationMethod() + "'. Only STRAIGHT_LINE is supported in V23.");
        }

        // STEP 4: Fail-Closed Applicable Approved Depreciation Policy
        PropertyDepreciationPolicy activePolicy = policyRepository
                .findTopByPropertyIdAndEffectiveDateLessThanEqualOrderByPolicyVersionDesc(property.getId(), accountingDate)
                .orElseThrow(() -> new BusinessValidationException(
                        "Depreciation blocked: property has no approved depreciation policy effective on or before " + accountingDate));

        if (activePolicy.getStatus() != DepreciationPolicyStatus.APPROVED) {
            throw new BusinessValidationException("Depreciation blocked: property depreciation policy status is " + activePolicy.getStatus());
        }

        // STEP 5: Schedule Eligibility & Straight-Line Calculation (under parent asset lock)
        List<FixedAssetDepreciationEntry> priorEntries =
                entryRepository.findByPropertyIdAndFixedAssetIdOrderByDepreciationMonthAsc(property.getId(), asset.getId());

        if (!priorEntries.isEmpty()) {
            UUID firstPolicyId = priorEntries.get(0).getDepreciationPolicyId();
            PropertyDepreciationPolicy firstPolicy = policyRepository.findById(firstPolicyId)
                    .orElseThrow(() -> new BusinessValidationException("Initial depreciation policy not found"));
            if (firstPolicy.getPartialMonthConvention() != activePolicy.getPartialMonthConvention()) {
                throw new BusinessValidationException("Cannot change partialMonthConvention from "
                        + firstPolicy.getPartialMonthConvention() + " to " + activePolicy.getPartialMonthConvention()
                        + " on an already-started depreciation schedule");
            }
        }

        LocalDate inServiceMonth = asset.getInServiceDate().withDayOfMonth(1);
        LocalDate firstEligibleMonth;
        LocalDate lastEligibleMonth;
        if (activePolicy.getPartialMonthConvention() == PartialMonthConvention.NEXT_FULL_MONTH) {
            firstEligibleMonth = inServiceMonth.plusMonths(1);
            lastEligibleMonth = firstEligibleMonth.plusMonths(asset.getUsefulLifeMonths() - 1L);
        } else if (activePolicy.getPartialMonthConvention() == PartialMonthConvention.FULL_MONTH_IN_SERVICE) {
            firstEligibleMonth = inServiceMonth;
            lastEligibleMonth = firstEligibleMonth.plusMonths(asset.getUsefulLifeMonths() - 1L);
        } else {
            firstEligibleMonth = inServiceMonth;
            if (asset.getInServiceDate().getDayOfMonth() == 1) {
                lastEligibleMonth = firstEligibleMonth.plusMonths(asset.getUsefulLifeMonths() - 1L);
            } else {
                lastEligibleMonth = firstEligibleMonth.plusMonths(asset.getUsefulLifeMonths());
            }
        }

        if (depreciationMonth.isBefore(firstEligibleMonth)) {
            throw new BusinessValidationException("Depreciation month " + depreciationMonth
                    + " precedes asset first eligible depreciation month " + firstEligibleMonth);
        }
        if (depreciationMonth.isAfter(lastEligibleMonth)) {
            throw new BusinessValidationException("Depreciation month " + depreciationMonth
                    + " exceeds asset final eligible schedule month " + lastEligibleMonth);
        }
        if (depreciationMonth.isAfter(firstEligibleMonth)) {
            LocalDate requiredPrev = depreciationMonth.minusMonths(1);
            boolean prevPosted = priorEntries.stream().anyMatch(e -> requiredPrev.equals(e.getDepreciationMonth()));
            if (!prevPosted) {
                throw new BusinessValidationException("Prior depreciation month " + requiredPrev
                        + " must be posted before " + depreciationMonth);
            }
        }

        BigDecimal depreciableAmount = asset.getAcquisitionCost().subtract(asset.getSalvageValue()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal priorCumulative = priorEntries.stream()
                .map(FixedAssetDepreciationEntry::getDepreciationAmount)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        BigDecimal remainingDepreciable = depreciableAmount.subtract(priorCumulative).setScale(2, RoundingMode.HALF_UP);

        if (remainingDepreciable.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Fixed asset " + asset.getAssetCode() + " is already fully depreciated");
        }

        BigDecimal baseMonthly = depreciableAmount.divide(BigDecimal.valueOf(asset.getUsefulLifeMonths()), 2, RoundingMode.HALF_UP);
        BigDecimal depreciationAmount;
        if (depreciationMonth.equals(lastEligibleMonth)) {
            depreciationAmount = remainingDepreciable;
        } else if (activePolicy.getPartialMonthConvention() == PartialMonthConvention.PRO_RATA_ACTUAL_DAYS
                && depreciationMonth.equals(firstEligibleMonth)
                && asset.getInServiceDate().getDayOfMonth() > 1) {
            int daysInMonth = monthEnd.lengthOfMonth();
            int daysInService = daysInMonth - asset.getInServiceDate().getDayOfMonth() + 1;
            depreciationAmount = baseMonthly
                    .multiply(BigDecimal.valueOf(daysInService))
                    .divide(BigDecimal.valueOf(daysInMonth), 2, RoundingMode.HALF_UP);
        } else {
            depreciationAmount = baseMonthly;
        }

        if (depreciationAmount.compareTo(remainingDepreciable) > 0) {
            depreciationAmount = remainingDepreciable;
        }
        if (depreciationAmount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new BusinessValidationException("Calculated depreciation amount is zero; no journal entry can be posted");
        }

        BigDecimal newCumulative = priorCumulative.add(depreciationAmount).setScale(2, RoundingMode.HALF_UP);
        BigDecimal newNbv = asset.getAcquisitionCost().subtract(newCumulative).setScale(2, RoundingMode.HALF_UP);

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

        // STEP 7: Resolve 5400 & 1590 Posting Accounts & Post V7 Journal
        UUID expenseAccountId = findPostingAccount(property.getId(), DEPRECIATION_EXPENSE_ACCOUNT_CODE);
        UUID accumAccountId = findPostingAccount(property.getId(), ACCUMULATED_DEPRECIATION_ACCOUNT_CODE);

        String actor = resolveCurrentActor();
        UUID entryId = UUID.randomUUID();
        UUID journalEntryId = UUID.randomUUID();
        Long nextJournalSeq = entryRepository.getNextJournalSequenceValue();
        String journalEntryNumber = "JRN-" + property.getCode() + "-" + nextJournalSeq;

        String journalDesc = String.format("Monthly depreciation (%s) for %s [%s]",
                depreciationMonth, asset.getAssetName(), asset.getAssetCode());

        jdbcTemplate.update("""
                INSERT INTO finance_journal_entries (
                    id, property_id, entry_number, accounting_period_id, transaction_date, accounting_date,
                    entry_type, status, currency, description, source_type, source_id, total_amount, created_by
                ) VALUES (?, ?, ?, ?, ?, ?, 'STANDARD', 'DRAFT', ?, ?, ?, ?, 0.00, ?)
                """,
                journalEntryId, property.getId(), journalEntryNumber, periodId,
                Date.valueOf(monthEnd), Date.valueOf(accountingDate),
                asset.getCurrency(), journalDesc, JOURNAL_SOURCE_TYPE, entryId, actor
        );

        jdbcTemplate.update("""
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount, description
                ) VALUES (?, ?, ?, 1, ?, ?, 0.00, ?)
                """,
                UUID.randomUUID(), property.getId(), journalEntryId, expenseAccountId, depreciationAmount,
                "Depreciation expense " + asset.getAssetCode() + " (" + depreciationMonth + ")"
        );

        jdbcTemplate.update("""
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, line_number, account_id, debit_amount, credit_amount, description
                ) VALUES (?, ?, ?, 2, ?, 0.00, ?, ?)
                """,
                UUID.randomUUID(), property.getId(), journalEntryId, accumAccountId, depreciationAmount,
                "Accumulated depreciation " + asset.getAssetCode() + " (" + depreciationMonth + ")"
        );

        executePostJournalEntry(journalEntryId, actor);

        // STEP 8: Persist Immutable Depreciation Entry
        Instant now = Instant.now();
        FixedAssetDepreciationEntry entry = new FixedAssetDepreciationEntry();
        entry.setId(entryId);
        entry.setPropertyId(property.getId());
        entry.setFixedAssetId(asset.getId());
        entry.setDepreciationMonth(depreciationMonth);
        entry.setAccountingDate(accountingDate);
        entry.setAccountingPeriodId(periodId);
        entry.setDepreciationAmount(depreciationAmount);
        entry.setCumulativeDepreciation(newCumulative);
        entry.setRemainingNetBookValue(newNbv);
        entry.setCurrency(asset.getCurrency());
        entry.setDepreciationMethod(asset.getDepreciationMethod());
        entry.setDepreciationPolicyId(activePolicy.getId());
        entry.setDepreciationPolicyVersion(activePolicy.getPolicyVersion());
        entry.setAssetPolicyId(asset.getPolicyId());
        entry.setAssetPolicyVersion(asset.getPolicyVersion());
        entry.setExpenseAccountId(expenseAccountId);
        entry.setAccumDeprAccountId(accumAccountId);
        entry.setJournalEntryId(journalEntryId);
        entry.setStatus("POSTED");
        entry.setPostedAt(now);
        entry.setCreatedAt(now);
        entry.setCreatedBy(actor);
        entry.setIdempotencyKey(cleanKey);
        entry.setRequestFingerprint(fingerprint);

        FixedAssetDepreciationEntry saved;
        try {
            saved = entryRepository.saveAndFlush(entry);
        } catch (DataIntegrityViolationException dive) {
            Optional<FixedAssetDepreciationEntry> concurrentOpt =
                    entryRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanKey);
            if (concurrentOpt.isPresent()) {
                FixedAssetDepreciationEntry winner = concurrentOpt.get();
                if (!winner.getRequestFingerprint().equals(fingerprint)) {
                    throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
                }
                return new IdempotentResult<>(mapper.toEntryResponse(winner), true, cleanKey);
            }
            throw dive;
        }

        String auditPayload = String.format(
                "{\"assetCode\":\"%s\",\"depreciationMonth\":\"%s\",\"depreciationAmount\":%s,\"cumulativeDepreciation\":%s,\"remainingNetBookValue\":%s,\"journalEntryNumber\":\"%s\"}",
                asset.getAssetCode(), depreciationMonth, depreciationAmount, newCumulative, newNbv, journalEntryNumber
        );
        insertFinanceAuditEvent(property.getId(), "FIXED_ASSET_DEPRECIATION_POSTED", "FIXED_ASSET_DEPRECIATION", saved.getId(), auditPayload, actor);

        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), saved.getId(), 201);
        }

        return new IdempotentResult<>(mapper.toEntryResponse(saved), false, cleanKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FixedAssetDepreciationEntryResponse> listDepreciationEntries(UUID propertyId, UUID assetId) {
        if (assetRepository.findByIdAndPropertyId(assetId, propertyId).isEmpty()) {
            throw new ResourceNotFoundException("Fixed asset not found with id: " + assetId);
        }
        return entryRepository.findByPropertyIdAndFixedAssetIdOrderByDepreciationMonthAsc(propertyId, assetId).stream()
                .map(mapper::toEntryResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public FixedAssetFinancialSummaryResponse getAssetFinancialSummary(UUID propertyId, UUID assetId) {
        FixedAsset asset = assetRepository.findByIdAndPropertyId(assetId, propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Fixed asset not found with id: " + assetId));

        List<FixedAssetDepreciationEntry> entries =
                entryRepository.findByPropertyIdAndFixedAssetIdOrderByDepreciationMonthAsc(propertyId, assetId);

        BigDecimal depreciableAmount = asset.getAcquisitionCost().subtract(asset.getSalvageValue()).setScale(2, RoundingMode.HALF_UP);
        BigDecimal totalPosted = entries.stream()
                .map(FixedAssetDepreciationEntry::getDepreciationAmount)
                .reduce(BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP), BigDecimal::add);
        BigDecimal currentNbv = asset.getAcquisitionCost().subtract(totalPosted).setScale(2, RoundingMode.HALF_UP);
        BigDecimal remaining = depreciableAmount.subtract(totalPosted).setScale(2, RoundingMode.HALF_UP);
        LocalDate lastMonth = entries.isEmpty() ? null : entries.get(entries.size() - 1).getDepreciationMonth();

        UUID latestDeprPolicyId = entries.isEmpty() ? null : entries.get(entries.size() - 1).getDepreciationPolicyId();
        Integer latestDeprPolicyVersion = entries.isEmpty() ? null : entries.get(entries.size() - 1).getDepreciationPolicyVersion();

        BigDecimal gl1590 = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.credit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_accounts a ON jl.account_id = a.id
                JOIN fixed_asset_depreciation_entries d ON d.journal_entry_id = jl.journal_entry_id
                WHERE d.property_id = ? AND d.fixed_asset_id = ? AND d.status = 'POSTED' AND a.account_code = '1590'
                """, BigDecimal.class, propertyId, assetId);
        BigDecimal gl5400 = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.debit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_accounts a ON jl.account_id = a.id
                JOIN fixed_asset_depreciation_entries d ON d.journal_entry_id = jl.journal_entry_id
                WHERE d.property_id = ? AND d.fixed_asset_id = ? AND d.status = 'POSTED' AND a.account_code = '5400'
                """, BigDecimal.class, propertyId, assetId);

        gl1590 = gl1590 != null ? gl1590.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        gl5400 = gl5400 != null ? gl5400.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);

        boolean reconciled = totalPosted.compareTo(gl1590) == 0 && totalPosted.compareTo(gl5400) == 0;

        return FixedAssetFinancialSummaryResponse.builder()
                .propertyId(propertyId)
                .fixedAssetId(asset.getId())
                .assetCode(asset.getAssetCode())
                .assetName(asset.getAssetName())
                .acquisitionCost(asset.getAcquisitionCost())
                .salvageValue(asset.getSalvageValue())
                .depreciableAmount(depreciableAmount)
                .totalPostedDepreciation(totalPosted)
                .currentNetBookValue(currentNbv)
                .remainingDepreciableAmount(remaining)
                .lastDepreciatedMonth(lastMonth)
                .usefulLifeMonths(asset.getUsefulLifeMonths())
                .depreciationMethod(asset.getDepreciationMethod())
                .appliedAssetPolicyId(asset.getPolicyId())
                .appliedAssetPolicyVersion(asset.getPolicyVersion())
                .appliedDepreciationPolicyId(latestDeprPolicyId)
                .appliedDepreciationPolicyVersion(latestDeprPolicyVersion)
                .depreciationComplete(remaining.compareTo(BigDecimal.ZERO) == 0)
                .subledgerGlReconciled(reconciled)
                .glAccumulatedDepreciation1590(gl1590)
                .glDepreciationExpense5400(gl5400)
                .build();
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
        if (value == null) {
            throw new BusinessValidationException(fieldName + " is required and must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.isEmpty()) {
            throw new BusinessValidationException(fieldName + " is required and must not be blank");
        }
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    private String resolveCurrentActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            throw new BusinessValidationException("Authenticated staff actor is required for depreciation operations");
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
