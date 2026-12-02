package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetLocationUpdateRequest;
import com.homestay.pms_backend.dto.request.PropertyAssetPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetResponse;
import com.homestay.pms_backend.dto.response.PropertyAssetPolicyResponse;

import java.util.List;
import java.util.UUID;

public interface FixedAssetService {

    IdempotentResult<PropertyAssetPolicyResponse> approveAssetPolicyIdempotent(
            UUID propertyId,
            String idempotencyKey,
            PropertyAssetPolicyCreateRequest request
    );

    PropertyAssetPolicyResponse approveAssetPolicy(
            UUID propertyId,
            String idempotencyKey,
            PropertyAssetPolicyCreateRequest request
    );

    List<PropertyAssetPolicyResponse> listAssetPolicies(UUID propertyId);

    IdempotentResult<FixedAssetResponse> registerFixedAssetIdempotent(
            UUID propertyId,
            String idempotencyKey,
            FixedAssetCreateRequest request
    );

    FixedAssetResponse registerFixedAsset(
            UUID propertyId,
            String idempotencyKey,
            FixedAssetCreateRequest request
    );

    List<FixedAssetResponse> listFixedAssets(UUID propertyId);

    FixedAssetResponse getFixedAsset(UUID propertyId, UUID assetId);

    FixedAssetResponse updateFixedAssetLocation(
            UUID propertyId,
            UUID assetId,
            FixedAssetLocationUpdateRequest request
    );
}
