package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetDepreciationCreateRequest;
import com.homestay.pms_backend.dto.request.PropertyDepreciationPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetDepreciationEntryResponse;
import com.homestay.pms_backend.dto.response.FixedAssetFinancialSummaryResponse;
import com.homestay.pms_backend.dto.response.PropertyDepreciationPolicyResponse;

import java.util.List;
import java.util.UUID;

public interface FixedAssetDepreciationService {

    IdempotentResult<PropertyDepreciationPolicyResponse> approveDepreciationPolicyIdempotent(
            UUID propertyId,
            String idempotencyKey,
            PropertyDepreciationPolicyCreateRequest request
    );

    PropertyDepreciationPolicyResponse approveDepreciationPolicy(
            UUID propertyId,
            String idempotencyKey,
            PropertyDepreciationPolicyCreateRequest request
    );

    List<PropertyDepreciationPolicyResponse> listDepreciationPolicies(UUID propertyId);

    IdempotentResult<FixedAssetDepreciationEntryResponse> postMonthlyDepreciationIdempotent(
            UUID propertyId,
            UUID assetId,
            String idempotencyKey,
            FixedAssetDepreciationCreateRequest request
    );

    FixedAssetDepreciationEntryResponse postMonthlyDepreciation(
            UUID propertyId,
            UUID assetId,
            String idempotencyKey,
            FixedAssetDepreciationCreateRequest request
    );

    List<FixedAssetDepreciationEntryResponse> listDepreciationEntries(UUID propertyId, UUID assetId);

    FixedAssetFinancialSummaryResponse getAssetFinancialSummary(UUID propertyId, UUID assetId);
}
