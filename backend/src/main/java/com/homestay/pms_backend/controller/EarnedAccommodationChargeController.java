package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.EarnedChargePostRequest;
import com.homestay.pms_backend.dto.response.EarnedAccommodationChargeResponse;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.EarnedAccommodationChargeService;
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
public class EarnedAccommodationChargeController {

    private final EarnedAccommodationChargeService earnedAccommodationChargeService;
    private final FolioAuthorizationGuard folioAuthorizationGuard;

    /**
     * Posts eligible earned accommodation room-night charge(s) against a V15 guest folio,
     * posting atomically to the V7 general ledger (Debit 1100 Guest AR, Credit 4000 Room Revenue).
     */
    @PostMapping("/api/v1/folios/{folioId}/earned-charges")
    public ResponseEntity<List<EarnedAccommodationChargeResponse>> postEarnedAccommodationCharges(
            @PathVariable UUID folioId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody(required = false) EarnedChargePostRequest request
    ) {
        folioAuthorizationGuard.requireEarnedChargePostForFolio(folioId);
        if (request == null) {
            request = new EarnedChargePostRequest();
        }
        IdempotentResult<List<EarnedAccommodationChargeResponse>> result =
                earnedAccommodationChargeService.postEarnedAccommodationChargesIdempotent(folioId, idempotencyKey, request);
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
     * Retrieves all earned accommodation charges posted for a guest folio in chronological order.
     */
    @GetMapping("/api/v1/folios/{folioId}/earned-charges")
    public ResponseEntity<List<EarnedAccommodationChargeResponse>> getEarnedChargesForFolio(
            @PathVariable UUID folioId
    ) {
        folioAuthorizationGuard.requireFolioReadForFolio(folioId);
        List<EarnedAccommodationChargeResponse> responses =
                earnedAccommodationChargeService.getEarnedChargesForFolio(folioId);
        return ResponseEntity.ok(responses);
    }

    /**
     * Retrieves the authoritative real-time financial projection and ledger reconciliation
     * for a guest folio (distinguishing accommodation estimate, draft incidentals, posted earned charges,
     * advance deposit liabilities, deposit applications, and accounts receivable).
     */
    @GetMapping("/api/v1/folios/{folioId}/financial-summary")
    public ResponseEntity<com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse> getFolioFinancialSummary(
            @PathVariable UUID folioId
    ) {
        folioAuthorizationGuard.requireFolioReadForFolio(folioId);
        com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse summary =
                earnedAccommodationChargeService.getFolioFinancialSummary(folioId);
        return ResponseEntity.ok(summary);
    }
}
