package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.FolioLineCreateRequest;
import com.homestay.pms_backend.dto.response.FolioLineResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.FolioService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class FolioController {

    private final FolioService folioService;
    private final FolioAuthorizationGuard folioAuthorizationGuard;

    /**
     * Creates or returns the single primary operational folio for a confirmed reservation.
     * Idempotent for repeated calls.
     */
    @PostMapping("/api/v1/reservations/{reservationId}/folio")
    public ResponseEntity<FolioResponse> getOrCreateReservationFolio(@PathVariable UUID reservationId) {
        folioAuthorizationGuard.requireFolioManageForReservation(reservationId);
        FolioResponse response = folioService.getOrCreateFolioForReservation(reservationId);
        return ResponseEntity.ok(response);
    }

    /**
     * Retrieves an existing folio for a reservation without implicit creation.
     */
    @GetMapping("/api/v1/reservations/{reservationId}/folio")
    public ResponseEntity<FolioResponse> getReservationFolio(@PathVariable UUID reservationId) {
        folioAuthorizationGuard.requireFolioReadForReservation(reservationId);
        FolioResponse response = folioService.getFolioByReservationId(reservationId);
        return ResponseEntity.ok(response);
    }

    /**
     * Retrieves folio details by folio ID.
     */
    @GetMapping("/api/v1/folios/{folioId}")
    public ResponseEntity<FolioResponse> getFolioById(@PathVariable UUID folioId) {
        folioAuthorizationGuard.requireFolioReadForFolio(folioId);
        FolioResponse response = folioService.getFolioById(folioId);
        return ResponseEntity.ok(response);
    }

    /**
     * Adds an unposted draft or scheduled charge to an open folio.
     */
    @PostMapping("/api/v1/folios/{folioId}/lines")
    public ResponseEntity<FolioLineResponse> addFolioLine(
            @PathVariable UUID folioId,
            @Valid @RequestBody FolioLineCreateRequest request) {
        folioAuthorizationGuard.requireFolioManageForFolio(folioId);
        FolioLineResponse response = folioService.addFolioLine(folioId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    /**
     * Cancels an existing unposted draft or scheduled folio line item.
     */
    @PostMapping("/api/v1/folios/{folioId}/lines/{lineId}/cancel")
    public ResponseEntity<FolioLineResponse> cancelFolioLine(
            @PathVariable UUID folioId,
            @PathVariable UUID lineId,
            @RequestParam(required = false) String reason) {
        folioAuthorizationGuard.requireFolioManageForFolio(folioId);
        FolioLineResponse response = folioService.cancelFolioLine(folioId, lineId, reason);
        return ResponseEntity.ok(response);
    }
}
