package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.FinanceReconciliationMatchConfirmRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationUnmatchRequest;
import com.homestay.pms_backend.dto.response.FinanceReconciliationMatchResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSuggestionResponse;
import com.homestay.pms_backend.enums.ReconciliationMatchStatus;
import com.homestay.pms_backend.security.authorization.FinanceReconciliationAuthorizationGuard;
import com.homestay.pms_backend.service.FinanceBankReconciliationMatchingService;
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
 * Property- and bank-account-scoped reconciliation matching endpoints (suggestions, draft confirm, draft unmatch).
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance/reconciliation/bank-accounts/{bankAccountId}")
public class FinanceReconciliationMatchingController {

    private final FinanceBankReconciliationMatchingService matchingService;
    private final FinanceReconciliationAuthorizationGuard authorizationGuard;

    @Autowired
    public FinanceReconciliationMatchingController(
            FinanceBankReconciliationMatchingService matchingService,
            FinanceReconciliationAuthorizationGuard authorizationGuard
    ) {
        this.matchingService = Objects.requireNonNull(matchingService);
        this.authorizationGuard = Objects.requireNonNull(authorizationGuard);
    }

    @GetMapping("/matching/suggestions")
    public ResponseEntity<Page<FinanceReconciliationSuggestionResponse>> listSuggestions(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(matchingService.listSuggestions(propertyId, bankAccountId, page, size));
    }

    @GetMapping("/matches")
    public ResponseEntity<Page<FinanceReconciliationMatchResponse>> listMatches(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @RequestParam(value = "status", required = false) ReconciliationMatchStatus status,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(matchingService.listMatches(propertyId, bankAccountId, status, page, size));
    }

    @PostMapping("/matches")
    public ResponseEntity<FinanceReconciliationMatchResponse> confirmMatch(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody FinanceReconciliationMatchConfirmRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        FinanceReconciliationMatchResponse response = matchingService.confirmMatch(
                propertyId, bankAccountId, idempotencyKey, request
        );
        return ResponseEntity.status(response.isReplayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(response);
    }

    @PostMapping("/matches/{matchId}/unmatch")
    public ResponseEntity<FinanceReconciliationMatchResponse> unmatchDraftMatch(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID matchId,
            @Valid @RequestBody FinanceReconciliationUnmatchRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        return ResponseEntity.ok(matchingService.unmatchDraftMatch(propertyId, bankAccountId, matchId, request));
    }
}
