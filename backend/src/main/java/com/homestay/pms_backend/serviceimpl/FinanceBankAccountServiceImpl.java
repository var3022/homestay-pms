package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FinanceBankAccountCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankAccountStatusUpdateRequest;
import com.homestay.pms_backend.dto.response.FinanceBankAccountResponse;
import com.homestay.pms_backend.entity.FinanceBankAccount;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.DuplicateResourceException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.FinanceBankAccountRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.service.FinanceBankAccountService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class FinanceBankAccountServiceImpl implements FinanceBankAccountService {

    private static final Pattern UNMASKED_DIGITS_PATTERN = Pattern.compile(".*[0-9]{7,}.*");

    private final FinanceBankAccountRepository bankAccountRepository;
    private final PropertyRepository propertyRepository;
    private final NamedParameterJdbcTemplate jdbcTemplate;

    @Autowired
    public FinanceBankAccountServiceImpl(
            FinanceBankAccountRepository bankAccountRepository,
            PropertyRepository propertyRepository,
            NamedParameterJdbcTemplate jdbcTemplate
    ) {
        this.bankAccountRepository = Objects.requireNonNull(bankAccountRepository);
        this.propertyRepository = Objects.requireNonNull(propertyRepository);
        this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate);
    }

    @Override
    @Transactional(readOnly = true)
    public List<FinanceBankAccountResponse> listBankAccounts(UUID propertyId) {
        requirePropertyExists(propertyId);
        List<FinanceBankAccount> accounts = bankAccountRepository.findAllByPropertyIdOrderByCreatedAtAscIdAsc(propertyId);
        if (accounts.isEmpty()) {
            return List.of();
        }
        Map<UUID, GlAccountInfo> glById = loadGlAccountsByIds(
                propertyId,
                accounts.stream().map(FinanceBankAccount::getGlAccountId).distinct().toList()
        );
        return accounts.stream()
                .map(acc -> toResponse(acc, glById.get(acc.getGlAccountId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public FinanceBankAccountResponse getBankAccount(UUID propertyId, UUID bankAccountId) {
        requirePropertyExists(propertyId);
        FinanceBankAccount account = bankAccountRepository.findByIdAndPropertyId(bankAccountId, propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Bank account not found with id: " + bankAccountId));
        GlAccountInfo glInfo = loadGlAccount(propertyId, account.getGlAccountId());
        return toResponse(account, glInfo);
    }

    @Override
    @Transactional
    public FinanceBankAccountResponse registerBankAccount(UUID propertyId, FinanceBankAccountCreateRequest request) {
        requirePropertyExists(propertyId);
        if (request == null) {
            throw new BusinessValidationException("Bank account request body is required.");
        }

        GlAccountInfo glInfo = loadGlAccount(propertyId, request.getGlAccountId());
        validateEligibleBankGlAccount(glInfo, true);

        String trimmedLabel = normalizeRequired(request.getAccountLabel(), "accountLabel");
        String trimmedBankName = normalizeRequired(request.getBankName(), "bankName");
        String maskedNumber = normalizeOptional(request.getMaskedAccountNumber());
        if (maskedNumber != null) {
            if (maskedNumber.length() < 4 || maskedNumber.length() > 32) {
                throw new BusinessValidationException("maskedAccountNumber must be between 4 and 32 characters.");
            }
            String digitsOnly = maskedNumber.replaceAll("[^0-9]", "");
            if (UNMASKED_DIGITS_PATTERN.matcher(maskedNumber).matches() || digitsOnly.length() > 6) {
                throw new BusinessValidationException(
                        "Full unmasked bank account numbers are not permitted; provide a masked reference such as XXXX1234."
                );
            }
        }

        String baseCurrency = loadBaseCurrency(propertyId);
        String resolvedCurrency = normalizeOptional(request.getCurrency());
        if (resolvedCurrency == null) {
            resolvedCurrency = baseCurrency;
        } else if (!resolvedCurrency.equals(baseCurrency)) {
            throw new BusinessValidationException(
                    "Bank account currency '" + resolvedCurrency + "' must match property base currency '" + baseCurrency + "'."
            );
        }

        if (bankAccountRepository.existsByPropertyIdAndGlAccountId(propertyId, glInfo.id())) {
            throw new DuplicateResourceException(
                    "GL account " + glInfo.accountCode() + " is already mapped to a bank account for this property."
            );
        }
        if (bankAccountRepository.existsByPropertyIdAndAccountLabelIgnoreCase(propertyId, trimmedLabel)) {
            throw new DuplicateResourceException(
                    "A bank account with label '" + trimmedLabel + "' already exists for this property."
            );
        }

        Instant now = Instant.now();
        FinanceBankAccount entity = new FinanceBankAccount();
        entity.setId(UUID.randomUUID());
        entity.setPropertyId(propertyId);
        entity.setGlAccountId(glInfo.id());
        entity.setAccountLabel(trimmedLabel);
        entity.setBankName(trimmedBankName);
        entity.setAccountHolderName(normalizeOptional(request.getAccountHolderName()));
        entity.setMaskedAccountNumber(maskedNumber);
        entity.setIfscOrBranchCode(normalizeOptional(request.getIfscOrBranchCode()));
        entity.setAccountType(request.getAccountType());
        entity.setCurrency(resolvedCurrency);
        entity.setOpeningReconciliationBalance(null);
        entity.setOpeningReconciliationDate(null);
        entity.setActive(true);
        entity.setDeactivatedAt(null);
        entity.setCreatedBy(resolveActor());
        entity.setCreatedAt(now);
        entity.setUpdatedAt(now);

        try {
            FinanceBankAccount saved = bankAccountRepository.saveAndFlush(entity);
            return toResponse(saved, glInfo);
        } catch (DataIntegrityViolationException ex) {
            throw new DuplicateResourceException(
                    "Bank account conflicts with an existing GL mapping or account label for this property."
            );
        }
    }

    @Override
    @Transactional
    public FinanceBankAccountResponse updateBankAccountStatus(
            UUID propertyId,
            UUID bankAccountId,
            FinanceBankAccountStatusUpdateRequest request
    ) {
        requirePropertyExists(propertyId);
        if (request == null || request.getActive() == null) {
            throw new BusinessValidationException("Target active status is required.");
        }

        FinanceBankAccount account = bankAccountRepository.findByIdAndPropertyId(bankAccountId, propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Bank account not found with id: " + bankAccountId));
        GlAccountInfo glInfo = loadGlAccount(propertyId, account.getGlAccountId());

        boolean targetActive = request.getActive();
        if (account.isActive() == targetActive) {
            return toResponse(account, glInfo);
        }

        Instant now = Instant.now();
        if (targetActive) {
            validateEligibleBankGlAccount(glInfo, true);
            account.setActive(true);
            account.setDeactivatedAt(null);
        } else {
            account.setActive(false);
            account.setDeactivatedAt(now);
        }
        account.setUpdatedAt(now);

        FinanceBankAccount saved = bankAccountRepository.saveAndFlush(account);
        return toResponse(saved, glInfo);
    }

    private void requirePropertyExists(UUID propertyId) {
        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }
    }

    private GlAccountInfo loadGlAccount(UUID propertyId, UUID glAccountId) {
        String sql = """
                SELECT id, account_code, account_name, account_type, account_category,
                       standard_mapping_code, is_allow_posting, is_active
                FROM finance_accounts
                WHERE property_id = :propertyId
                  AND id = :glAccountId
                """;
        List<GlAccountInfo> rows = jdbcTemplate.query(
                sql,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("glAccountId", glAccountId),
                (rs, rowNum) -> new GlAccountInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("account_code"),
                        rs.getString("account_name"),
                        rs.getString("account_type"),
                        rs.getString("account_category"),
                        rs.getString("standard_mapping_code"),
                        rs.getBoolean("is_allow_posting"),
                        rs.getBoolean("is_active")
                )
        );
        if (rows.isEmpty()) {
            throw new BusinessValidationException(
                    "GL account " + glAccountId + " does not exist for property " + propertyId + "."
            );
        }
        return rows.get(0);
    }

    private Map<UUID, GlAccountInfo> loadGlAccountsByIds(UUID propertyId, List<UUID> glAccountIds) {
        String sql = """
                SELECT id, account_code, account_name, account_type, account_category,
                       standard_mapping_code, is_allow_posting, is_active
                FROM finance_accounts
                WHERE property_id = :propertyId
                  AND id IN (:glAccountIds)
                """;
        List<GlAccountInfo> rows = jdbcTemplate.query(
                sql,
                new MapSqlParameterSource()
                        .addValue("propertyId", propertyId)
                        .addValue("glAccountIds", glAccountIds),
                (rs, rowNum) -> new GlAccountInfo(
                        rs.getObject("id", UUID.class),
                        rs.getString("account_code"),
                        rs.getString("account_name"),
                        rs.getString("account_type"),
                        rs.getString("account_category"),
                        rs.getString("standard_mapping_code"),
                        rs.getBoolean("is_allow_posting"),
                        rs.getBoolean("is_active")
                )
        );
        return rows.stream().collect(Collectors.toMap(GlAccountInfo::id, g -> g));
    }

    private void validateEligibleBankGlAccount(GlAccountInfo gl, boolean requireActiveGl) {
        if (!"ASSET".equals(gl.accountType())) {
            throw new BusinessValidationException(
                    "GL account " + gl.accountCode() + " must have accountType ASSET."
            );
        }
        if ("CASH_AND_EQUIVALENTS".equals(gl.accountCategory())
                || "USALI_CASH".equals(gl.standardMappingCode())
                || "1010".equals(gl.accountCode())) {
            throw new BusinessValidationException(
                    "Cash GL account " + gl.accountCode() + " cannot be mapped as a physical bank account."
            );
        }
        if ("CLEARING".equals(gl.accountCategory())
                || "USALI_CLEARING".equals(gl.standardMappingCode())
                || "1030".equals(gl.accountCode())) {
            throw new BusinessValidationException(
                    "Payment gateway clearing GL account " + gl.accountCode() + " cannot be mapped as a physical bank account."
            );
        }
        if (!"BANK".equals(gl.accountCategory())) {
            throw new BusinessValidationException(
                    "GL account " + gl.accountCode() + " must have accountCategory BANK."
            );
        }
        if (!gl.allowPosting()) {
            throw new BusinessValidationException(
                    "GL account " + gl.accountCode() + " must allow direct posting."
            );
        }
        if (requireActiveGl && !gl.active()) {
            throw new BusinessValidationException(
                    "GL account " + gl.accountCode() + " must be active."
            );
        }
    }

    private String loadBaseCurrency(UUID propertyId) {
        String sql = """
                SELECT base_currency
                FROM property_financial_settings
                WHERE property_id = :propertyId
                """;
        List<String> rows = jdbcTemplate.query(
                sql,
                new MapSqlParameterSource("propertyId", propertyId),
                (rs, rowNum) -> rs.getString("base_currency")
        );
        return rows.isEmpty() ? "INR" : rows.get(0);
    }

    private String resolveActor() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getName())) {
            return "system";
        }
        return auth.getName();
    }

    private String normalizeRequired(String value, String fieldName) {
        String trimmed = normalizeOptional(value);
        if (trimmed == null) {
            throw new BusinessValidationException(fieldName + " is required.");
        }
        return trimmed;
    }

    private String normalizeOptional(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private FinanceBankAccountResponse toResponse(FinanceBankAccount acc, GlAccountInfo gl) {
        FinanceBankAccountResponse resp = new FinanceBankAccountResponse();
        resp.setId(acc.getId());
        resp.setPropertyId(acc.getPropertyId());
        resp.setGlAccountId(acc.getGlAccountId());
        if (gl != null) {
            resp.setGlAccountCode(gl.accountCode());
            resp.setGlAccountName(gl.accountName());
            resp.setStandardMappingCode(gl.standardMappingCode());
        }
        resp.setAccountLabel(acc.getAccountLabel());
        resp.setBankName(acc.getBankName());
        resp.setAccountHolderName(acc.getAccountHolderName());
        resp.setMaskedAccountNumber(acc.getMaskedAccountNumber());
        resp.setIfscOrBranchCode(acc.getIfscOrBranchCode());
        resp.setAccountType(acc.getAccountType());
        resp.setCurrency(acc.getCurrency());
        resp.setOpeningReconciliationBalance(acc.getOpeningReconciliationBalance());
        resp.setOpeningReconciliationDate(acc.getOpeningReconciliationDate());
        resp.setActive(acc.isActive());
        resp.setDeactivatedAt(acc.getDeactivatedAt());
        resp.setCreatedBy(acc.getCreatedBy());
        resp.setCreatedAt(acc.getCreatedAt());
        resp.setUpdatedAt(acc.getUpdatedAt());
        return resp;
    }

    private record GlAccountInfo(
            UUID id,
            String accountCode,
            String accountName,
            String accountType,
            String accountCategory,
            String standardMappingCode,
            boolean allowPosting,
            boolean active
    ) {
    }
}
