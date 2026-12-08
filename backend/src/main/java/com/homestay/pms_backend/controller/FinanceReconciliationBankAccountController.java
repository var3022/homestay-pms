package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.FinanceBankAccountCreateRequest;
import com.homestay.pms_backend.dto.request.FinanceBankAccountStatusUpdateRequest;
import com.homestay.pms_backend.dto.response.FinanceBankAccountResponse;
import com.homestay.pms_backend.security.authorization.FinanceReconciliationAuthorizationGuard;
import com.homestay.pms_backend.service.FinanceBankAccountService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Property-scoped bank account metadata and GL mapping endpoints for reconciliation foundation.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance/reconciliation/bank-accounts")
public class FinanceReconciliationBankAccountController {

    private final FinanceBankAccountService bankAccountService;
    private final FinanceReconciliationAuthorizationGuard authorizationGuard;

    @Autowired
    public FinanceReconciliationBankAccountController(
            FinanceBankAccountService bankAccountService,
            FinanceReconciliationAuthorizationGuard authorizationGuard
    ) {
        this.bankAccountService = Objects.requireNonNull(bankAccountService);
        this.authorizationGuard = Objects.requireNonNull(authorizationGuard);
    }

    @GetMapping
    public ResponseEntity<List<FinanceBankAccountResponse>> listBankAccounts(@PathVariable UUID propertyId) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(bankAccountService.listBankAccounts(propertyId));
    }

    @PostMapping
    public ResponseEntity<FinanceBankAccountResponse> registerBankAccount(
            @PathVariable UUID propertyId,
            @Valid @RequestBody FinanceBankAccountCreateRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(bankAccountService.registerBankAccount(propertyId, request));
    }

    @GetMapping("/{bankAccountId}")
    public ResponseEntity<FinanceBankAccountResponse> getBankAccount(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(bankAccountService.getBankAccount(propertyId, bankAccountId));
    }

    @PatchMapping("/{bankAccountId}/status")
    public ResponseEntity<FinanceBankAccountResponse> updateBankAccountStatus(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @Valid @RequestBody FinanceBankAccountStatusUpdateRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        return ResponseEntity.ok(bankAccountService.updateBankAccountStatus(propertyId, bankAccountId, request));
    }
}
