package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetLocationUpdateRequest;
import com.homestay.pms_backend.dto.request.PropertyAssetPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetResponse;
import com.homestay.pms_backend.dto.response.PropertyAssetPolicyResponse;
import com.homestay.pms_backend.security.authorization.FixedAssetAuthorizationGuard;
import com.homestay.pms_backend.service.FixedAssetService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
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
public class FixedAssetController {

    private final FixedAssetService fixedAssetService;
    private final FixedAssetAuthorizationGuard authorizationGuard;

    @Autowired
    public FixedAssetController(
            FixedAssetService fixedAssetService,
            FixedAssetAuthorizationGuard authorizationGuard
    ) {
        this.fixedAssetService = Objects.requireNonNull(fixedAssetService);
        this.authorizationGuard = Objects.requireNonNull(authorizationGuard);
    }

    @PostMapping("/asset-policies")
    public ResponseEntity<PropertyAssetPolicyResponse> approveAssetPolicy(
            @PathVariable UUID propertyId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody PropertyAssetPolicyCreateRequest request
    ) {
        authorizationGuard.requireFixedAssetManage(propertyId);
        IdempotentResult<PropertyAssetPolicyResponse> result =
                fixedAssetService.approveAssetPolicyIdempotent(propertyId, idempotencyKey, request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result.data());
    }

    @GetMapping("/asset-policies")
    public ResponseEntity<List<PropertyAssetPolicyResponse>> listAssetPolicies(
            @PathVariable UUID propertyId
    ) {
        authorizationGuard.requireFixedAssetRead(propertyId);
        return ResponseEntity.ok(fixedAssetService.listAssetPolicies(propertyId));
    }

    @PostMapping("/fixed-assets")
    public ResponseEntity<FixedAssetResponse> registerFixedAsset(
            @PathVariable UUID propertyId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody FixedAssetCreateRequest request
    ) {
        authorizationGuard.requireFixedAssetManage(propertyId);
        IdempotentResult<FixedAssetResponse> result =
                fixedAssetService.registerFixedAssetIdempotent(propertyId, idempotencyKey, request);
        HttpStatus status = result.replayed() ? HttpStatus.OK : HttpStatus.CREATED;
        return ResponseEntity.status(status).body(result.data());
    }

    @GetMapping("/fixed-assets")
    public ResponseEntity<List<FixedAssetResponse>> listFixedAssets(
            @PathVariable UUID propertyId
    ) {
        authorizationGuard.requireFixedAssetRead(propertyId);
        return ResponseEntity.ok(fixedAssetService.listFixedAssets(propertyId));
    }

    @GetMapping("/fixed-assets/{assetId}")
    public ResponseEntity<FixedAssetResponse> getFixedAsset(
            @PathVariable UUID propertyId,
            @PathVariable UUID assetId
    ) {
        authorizationGuard.requireFixedAssetRead(propertyId);
        return ResponseEntity.ok(fixedAssetService.getFixedAsset(propertyId, assetId));
    }

    @PatchMapping("/fixed-assets/{assetId}/location")
    public ResponseEntity<FixedAssetResponse> updateFixedAssetLocation(
            @PathVariable UUID propertyId,
            @PathVariable UUID assetId,
            @RequestBody FixedAssetLocationUpdateRequest request
    ) {
        authorizationGuard.requireFixedAssetManage(propertyId);
        return ResponseEntity.ok(fixedAssetService.updateFixedAssetLocation(propertyId, assetId, request));
    }
}
