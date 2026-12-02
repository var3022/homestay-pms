package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetDepreciationCreateRequest;
import com.homestay.pms_backend.dto.request.PropertyDepreciationPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetDepreciationEntryResponse;
import com.homestay.pms_backend.dto.response.FixedAssetFinancialSummaryResponse;
import com.homestay.pms_backend.dto.response.PropertyDepreciationPolicyResponse;
import com.homestay.pms_backend.security.authorization.FixedAssetAuthorizationGuard;
import com.homestay.pms_backend.service.FixedAssetDepreciationService;
import org.springframework.beans.factory.annotation.Autowired;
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
import java.util.Objects;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/properties/{propertyId}")
public class FixedAssetDepreciationController {

    private final FixedAssetDepreciationService depreciationService;
    private final FixedAssetAuthorizationGuard authorizationGuard;

    @Autowired
    public FixedAssetDepreciationController(
            FixedAssetDepreciationService depreciationService,
            FixedAssetAuthorizationGuard authorizationGuard
    ) {
        this.depreciationService = Objects.requireNonNull(depreciationService);
        this.authorizationGuard = Objects.requireNonNull(authorizationGuard);
    }

    @PostMapping("/depreciation-policies")
    public ResponseEntity<PropertyDepreciationPolicyResponse> approveDepreciationPolicy(
            @PathVariable UUID propertyId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody PropertyDepreciationPolicyCreateRequest request
    ) {
        authorizationGuard.requireFixedAssetManage(propertyId);
        IdempotentResult<PropertyDepreciationPolicyResponse> result =
                depreciationService.approveDepreciationPolicyIdempotent(propertyId, idempotencyKey, request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result.data());
    }

    @GetMapping("/depreciation-policies")
    public ResponseEntity<List<PropertyDepreciationPolicyResponse>> listDepreciationPolicies(
            @PathVariable UUID propertyId
    ) {
        authorizationGuard.requireFixedAssetRead(propertyId);
        return ResponseEntity.ok(depreciationService.listDepreciationPolicies(propertyId));
    }

    @PostMapping("/fixed-assets/{assetId}/depreciation")
    public ResponseEntity<FixedAssetDepreciationEntryResponse> postMonthlyDepreciation(
            @PathVariable UUID propertyId,
            @PathVariable UUID assetId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody FixedAssetDepreciationCreateRequest request
    ) {
        authorizationGuard.requireFixedAssetManage(propertyId);
        IdempotentResult<FixedAssetDepreciationEntryResponse> result =
                depreciationService.postMonthlyDepreciationIdempotent(propertyId, assetId, idempotencyKey, request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result.data());
    }

    @GetMapping("/fixed-assets/{assetId}/depreciation-entries")
    public ResponseEntity<List<FixedAssetDepreciationEntryResponse>> listDepreciationEntries(
            @PathVariable UUID propertyId,
            @PathVariable UUID assetId
    ) {
        authorizationGuard.requireFixedAssetRead(propertyId);
        return ResponseEntity.ok(depreciationService.listDepreciationEntries(propertyId, assetId));
    }

    @GetMapping("/fixed-assets/{assetId}/financial-summary")
    public ResponseEntity<FixedAssetFinancialSummaryResponse> getAssetFinancialSummary(
            @PathVariable UUID propertyId,
            @PathVariable UUID assetId
    ) {
        authorizationGuard.requireFixedAssetRead(propertyId);
        return ResponseEntity.ok(depreciationService.getAssetFinancialSummary(propertyId, assetId));
    }
}
