package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.OwnerCapitalContributionRequest;
import com.homestay.pms_backend.dto.response.OwnerCapitalContributionResponse;
import com.homestay.pms_backend.security.authorization.OwnerCapitalAuthorizationGuard;
import com.homestay.pms_backend.service.OwnerCapitalService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/properties/{propertyId}/owner-capital-contributions")
public class OwnerCapitalController {

    private final OwnerCapitalService ownerCapitalService;
    private final OwnerCapitalAuthorizationGuard authorizationGuard;

    @Autowired
    public OwnerCapitalController(
            OwnerCapitalService ownerCapitalService,
            OwnerCapitalAuthorizationGuard authorizationGuard
    ) {
        this.ownerCapitalService = ownerCapitalService;
        this.authorizationGuard = authorizationGuard;
    }

    @PostMapping
    public ResponseEntity<OwnerCapitalContributionResponse> recordContribution(
            @PathVariable UUID propertyId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody OwnerCapitalContributionRequest request
    ) {
        authorizationGuard.requireOwnerCapitalManage(propertyId);
        IdempotentResult<OwnerCapitalContributionResponse> result =
                ownerCapitalService.recordContributionIdempotent(propertyId, idempotencyKey, request);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", result.idempotencyKey());
        if (result.replayed()) {
            headers.set("Idempotent-Replayed", "true");
            return new ResponseEntity<>(result.data(), headers, HttpStatus.OK);
        }
        return new ResponseEntity<>(result.data(), headers, HttpStatus.CREATED);
    }

    @GetMapping
    public ResponseEntity<List<OwnerCapitalContributionResponse>> getContributionsForProperty(
            @PathVariable UUID propertyId,
            @RequestParam(value = "ownerId", required = false) UUID ownerId
    ) {
        authorizationGuard.requireOwnerCapitalRead(propertyId);
        return ResponseEntity.ok(ownerCapitalService.getContributionsForProperty(propertyId, ownerId));
    }
}
