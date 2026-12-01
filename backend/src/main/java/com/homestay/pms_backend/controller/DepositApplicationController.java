package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.DepositApplicationRequest;
import com.homestay.pms_backend.dto.response.DepositApplicationResponse;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.DepositApplicationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/folios/{folioId}/deposit-applications")
public class DepositApplicationController {

    private final DepositApplicationService depositApplicationService;
    private final FolioAuthorizationGuard folioAuthorizationGuard;

    @Autowired
    public DepositApplicationController(
            DepositApplicationService depositApplicationService,
            FolioAuthorizationGuard folioAuthorizationGuard
    ) {
        this.depositApplicationService = depositApplicationService;
        this.folioAuthorizationGuard = folioAuthorizationGuard;
    }

    @PostMapping
    public ResponseEntity<DepositApplicationResponse> applyDeposit(
            @PathVariable UUID folioId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @Valid @RequestBody DepositApplicationRequest request
    ) {
        folioAuthorizationGuard.requireDepositApplicationPostForFolio(folioId);

        IdempotentResult<DepositApplicationResponse> result =
                depositApplicationService.applyDepositIdempotent(folioId, idempotencyKey, request);

        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", result.idempotencyKey());
        if (result.replayed()) {
            headers.set("Idempotent-Replayed", "true");
            return new ResponseEntity<>(result.data(), headers, HttpStatus.OK);
        }
        return new ResponseEntity<>(result.data(), headers, HttpStatus.CREATED);
    }

    @GetMapping
    public ResponseEntity<List<DepositApplicationResponse>> getDepositApplications(
            @PathVariable UUID folioId
    ) {
        folioAuthorizationGuard.requireFolioReadForFolio(folioId);

        List<DepositApplicationResponse> responses =
                depositApplicationService.getDepositApplicationsForFolio(folioId);

        return ResponseEntity.ok(responses);
    }
}
