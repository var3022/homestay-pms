package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.OwnerCapitalContributionRequest;
import com.homestay.pms_backend.dto.request.PropertyOwnerCreateRequest;
import com.homestay.pms_backend.dto.response.OwnerCapitalContributionResponse;
import com.homestay.pms_backend.dto.response.PropertyOwnerResponse;

import java.util.List;
import java.util.UUID;

public interface OwnerCapitalService {

    PropertyOwnerResponse registerOwner(UUID propertyId, PropertyOwnerCreateRequest request);

    List<PropertyOwnerResponse> getOwnersForProperty(UUID propertyId);

    OwnerCapitalContributionResponse recordContribution(
            UUID propertyId,
            String idempotencyKey,
            OwnerCapitalContributionRequest request
    );

    IdempotentResult<OwnerCapitalContributionResponse> recordContributionIdempotent(
            UUID propertyId,
            String idempotencyKey,
            OwnerCapitalContributionRequest request
    );

    List<OwnerCapitalContributionResponse> getContributionsForProperty(UUID propertyId, UUID ownerId);
}
