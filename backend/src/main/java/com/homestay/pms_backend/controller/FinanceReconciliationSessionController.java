package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachImportRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachMatchRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationDraftClassificationRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCancelRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionPreviewResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSnapshotResponse;
import com.homestay.pms_backend.enums.ReconciliationSessionStatus;
import com.homestay.pms_backend.security.authorization.FinanceReconciliationAuthorizationGuard;
import com.homestay.pms_backend.service.FinanceBankReconciliationSessionService;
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
 * Property- and bank-account-scoped V29 draft reconciliation session and evidence ownership endpoints.
 * Finalization is intentionally excluded from V29.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance/reconciliation/bank-accounts/{bankAccountId}/sessions")
public class FinanceReconciliationSessionController {

    private final FinanceBankReconciliationSessionService sessionService;
    private final FinanceReconciliationAuthorizationGuard authorizationGuard;

    @Autowired
    public FinanceReconciliationSessionController(
            FinanceBankReconciliationSessionService sessionService,
            FinanceReconciliationAuthorizationGuard authorizationGuard
    ) {
        this.sessionService = Objects.requireNonNull(sessionService);
        this.authorizationGuard = Objects.requireNonNull(authorizationGuard);
    }

    @PostMapping
    public ResponseEntity<FinanceReconciliationSessionResponse> createSession(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody FinanceReconciliationSessionCreateRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        FinanceReconciliationSessionResponse response = sessionService.createSession(
                propertyId, bankAccountId, idempotencyKey, request
        );
        return ResponseEntity.status(response.isReplayed() ? HttpStatus.OK : HttpStatus.CREATED)
                .body(response);
    }

    @GetMapping
    public ResponseEntity<Page<FinanceReconciliationSessionResponse>> listSessions(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @RequestParam(value = "status", required = false) ReconciliationSessionStatus status,
            @RequestParam(value = "page", required = false) Integer page,
            @RequestParam(value = "size", required = false) Integer size
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(sessionService.listSessions(propertyId, bankAccountId, status, page, size));
    }

    @GetMapping("/{sessionId}")
    public ResponseEntity<FinanceReconciliationSessionResponse> getSession(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID sessionId
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(sessionService.getSession(propertyId, bankAccountId, sessionId));
    }

    @PostMapping("/{sessionId}/imports")
    public ResponseEntity<FinanceReconciliationSessionResponse> attachImport(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID sessionId,
            @Valid @RequestBody FinanceReconciliationAttachImportRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        return ResponseEntity.ok(sessionService.attachImport(propertyId, bankAccountId, sessionId, request));
    }

    @PostMapping("/{sessionId}/matches")
    public ResponseEntity<FinanceReconciliationSessionResponse> attachMatch(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID sessionId,
            @Valid @RequestBody FinanceReconciliationAttachMatchRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        return ResponseEntity.ok(sessionService.attachMatch(propertyId, bankAccountId, sessionId, request));
    }

    @PostMapping("/{sessionId}/classifications")
    public ResponseEntity<FinanceReconciliationSessionResponse> upsertDraftClassification(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID sessionId,
            @Valid @RequestBody FinanceReconciliationDraftClassificationRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        return ResponseEntity.ok(sessionService.upsertDraftClassification(propertyId, bankAccountId, sessionId, request));
    }

    @GetMapping("/{sessionId}/preview")
    public ResponseEntity<FinanceReconciliationSessionPreviewResponse> previewSession(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID sessionId
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(sessionService.previewSession(propertyId, bankAccountId, sessionId));
    }

    @PostMapping("/{sessionId}/cancel")
    public ResponseEntity<FinanceReconciliationSessionResponse> cancelSession(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID sessionId,
            @Valid @RequestBody FinanceReconciliationSessionCancelRequest request
    ) {
        authorizationGuard.requireReconciliationManage(propertyId);
        return ResponseEntity.ok(sessionService.cancelSession(propertyId, bankAccountId, sessionId, request));
    }

    @PostMapping("/{sessionId}/finalize")
    public ResponseEntity<FinanceReconciliationSnapshotResponse> finalizeSession(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID sessionId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        authorizationGuard.requireReconciliationFinalize(propertyId);
        return ResponseEntity.ok(sessionService.finalizeSession(propertyId, bankAccountId, sessionId, idempotencyKey));
    }

    @GetMapping("/{sessionId}/snapshot")
    public ResponseEntity<FinanceReconciliationSnapshotResponse> getSnapshot(
            @PathVariable UUID propertyId,
            @PathVariable UUID bankAccountId,
            @PathVariable UUID sessionId
    ) {
        authorizationGuard.requireReconciliationRead(propertyId);
        return ResponseEntity.ok(sessionService.getSnapshot(propertyId, bankAccountId, sessionId));
    }
}
