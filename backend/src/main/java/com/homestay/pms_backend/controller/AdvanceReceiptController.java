package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.AdvanceReceiptService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class AdvanceReceiptController {

    private final AdvanceReceiptService advanceReceiptService;
    private final FolioAuthorizationGuard folioAuthorizationGuard;

    /**
     * Records a verified guest advance payment receipt (CASH, UPI, or BANK_TRANSFER)
     * against a V15 guest folio, posting atomically to the V7 general ledger.
     */
    @PostMapping("/api/v1/folios/{folioId}/advance-receipts")
    public ResponseEntity<AdvanceReceiptResponse> recordAdvanceReceipt(
            @PathVariable UUID folioId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody AdvanceReceiptCreateRequest request
    ) {
        folioAuthorizationGuard.requirePaymentRecordForFolio(folioId);
        IdempotentResult<AdvanceReceiptResponse> result = advanceReceiptService.recordAdvanceReceiptIdempotent(folioId, idempotencyKey, request);
        HttpHeaders headers = new HttpHeaders();
        if (result.idempotencyKey() != null) {
            headers.set("Idempotency-Key", result.idempotencyKey());
        }
        if (result.replayed()) {
            headers.set("Idempotent-Replayed", "true");
            return ResponseEntity.ok().headers(headers).body(result.data());
        }
        return ResponseEntity.status(HttpStatus.CREATED).headers(headers).body(result.data());
    }

    /**
     * Retrieves the chronological advance receipt history for a guest folio.
     */
    @GetMapping("/api/v1/folios/{folioId}/advance-receipts")
    public ResponseEntity<List<AdvanceReceiptResponse>> getAdvanceReceiptsForFolio(
            @PathVariable UUID folioId
    ) {
        folioAuthorizationGuard.requireFolioReadForFolio(folioId);
        List<AdvanceReceiptResponse> responses = advanceReceiptService.getAdvanceReceiptsForFolio(folioId);
        return ResponseEntity.ok(responses);
    }
}
