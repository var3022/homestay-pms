package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.FinanceBankStatementManualImportRequest;
import com.homestay.pms_backend.dto.response.FinanceBankStatementImportResponse;
import com.homestay.pms_backend.dto.response.FinanceBankStatementLineResponse;
import com.homestay.pms_backend.security.authorization.FinanceReconciliationAuthorizationGuard;
import com.homestay.pms_backend.service.FinanceBankStatementImportService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Objects;
import java.util.UUID;

/**
 * Property- and bank-account-scoped manual statement import endpoints.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance/reconciliation/bank-accounts/{bankAccountId}/statement-imports")
public class FinanceBankStatementImportController {

    private final FinanceBankStatementImportService importService;
    private final FinanceReconciliationAuthorizationGuard authorizationGuard;

    @Autowired
    public FinanceBankStatementImportController(
            FinanceBankStatementImportService importService,
            FinanceReconciliationAuthorizationGuard authorizationGuard
    ) {
        this.importService = Objects.requireNonNull(importService);
        this.authorizationGuard = Objects.requireNonNull(authorizationGuard);
    }

    @PostMapping
    public ResponseEntity<FinanceBankStatementImportResponse> importManualStatement(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody FinanceBankStatementManualImportRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        FinanceBankStatementImportResponse response = importService.importManualStatement(
                propertyId, bankAccountId, idempotencyKey, request
        );
        return ResponseEntity.status(response.isReplayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(response);
    }

    @GetMapping
    public ResponseEntity<Page<FinanceBankStatementImportResponse>> listStatementImports(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(importService.listStatementImports(propertyId, bankAccountId, page, size));
    }

    @GetMapping("/{importBatchId}")
    public ResponseEntity<FinanceBankStatementImportResponse> getStatementImport(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID importBatchId
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(importService.getStatementImport(propertyId, bankAccountId, importBatchId));
    }

    @GetMapping("/{importBatchId}/lines")
    public ResponseEntity<Page<FinanceBankStatementLineResponse>> listStatementLines(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID importBatchId,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(importService.listStatementLines(propertyId, bankAccountId, importBatchId, page, size));
    }
}
