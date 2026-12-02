package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.GuestArCollectionCreateRequest;
import com.homestay.pms_backend.dto.response.GuestArCollectionResponse;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.GuestArCollectionService;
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
public class GuestArCollectionController {

    private final GuestArCollectionService guestArCollectionService;
    private final FolioAuthorizationGuard folioAuthorizationGuard;

    @PostMapping("/api/v1/folios/{folioId}/ar-collections")
    public ResponseEntity<GuestArCollectionResponse> collectGuestAr(
            @PathVariable UUID folioId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody GuestArCollectionCreateRequest request
    ) {
        folioAuthorizationGuard.requirePaymentRecordForFolio(folioId);
        IdempotentResult<GuestArCollectionResponse> result =
                guestArCollectionService.collectGuestArIdempotent(folioId, idempotencyKey, request);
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

    @GetMapping("/api/v1/folios/{folioId}/ar-collections")
    public ResponseEntity<List<GuestArCollectionResponse>> getCollectionsForFolio(
            @PathVariable UUID folioId
    ) {
        folioAuthorizationGuard.requireFolioReadForFolio(folioId);
        return ResponseEntity.ok(guestArCollectionService.getCollectionsForFolio(folioId));
    }
}
