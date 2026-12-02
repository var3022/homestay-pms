package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.FixedAssetResponse;
import com.homestay.pms_backend.dto.response.PropertyAssetPolicyResponse;
import com.homestay.pms_backend.entity.FixedAsset;
import com.homestay.pms_backend.entity.PropertyAssetPolicy;
import org.springframework.stereotype.Component;

@Component
public class FixedAssetMapper {

    public PropertyAssetPolicyResponse toPolicyResponse(PropertyAssetPolicy policy) {
        if (policy == null) {
            return null;
        }
        return PropertyAssetPolicyResponse.builder()
                .id(policy.getId())
                .propertyId(policy.getPropertyId())
                .policyVersion(policy.getPolicyVersion())
                .capitalizationStatus(policy.getCapitalizationStatus())
                .taxBasisStatus(policy.getTaxBasisStatus())
                .capitalizationThresholdAmount(policy.getCapitalizationThresholdAmount())
                .capitalizationRuleSummary(policy.getCapitalizationRuleSummary())
                .repairsVsCapitalPolicy(policy.getRepairsVsCapitalPolicy())
                .inServiceDatePolicy(policy.getInServiceDatePolicy())
                .salvageValuePolicy(policy.getSalvageValuePolicy())
                .defaultDepreciationMethod(policy.getDefaultDepreciationMethod())
                .categoryUsefulLivesMonths(policy.getCategoryUsefulLivesJson())
                .supportingPolicyReference(policy.getSupportingPolicyReference())
                .effectiveDate(policy.getEffectiveDate())
                .approvedBy(policy.getApprovedBy())
                .approvedAt(policy.getApprovedAt())
                .createdAt(policy.getCreatedAt())
                .build();
    }

    public FixedAssetResponse toAssetResponse(FixedAsset asset) {
        if (asset == null) {
            return null;
        }
        return FixedAssetResponse.builder()
                .id(asset.getId())
                .propertyId(asset.getPropertyId())
                .assetCode(asset.getAssetCode())
                .assetName(asset.getAssetName())
                .assetCategory(asset.getAssetCategory())
                .description(asset.getDescription())
                .acquisitionMethod(asset.getAcquisitionMethod())
                .acquisitionDate(asset.getAcquisitionDate())
                .inServiceDate(asset.getInServiceDate())
                .accountingDate(asset.getAccountingDate())
                .acquisitionCost(asset.getAcquisitionCost())
                .salvageValue(asset.getSalvageValue())
                .usefulLifeMonths(asset.getUsefulLifeMonths())
                .depreciationMethod(asset.getDepreciationMethod())
                .currency(asset.getCurrency())
                .vendorId(asset.getVendorId())
                .policyId(asset.getPolicyId())
                .policyVersion(asset.getPolicyVersion())
                .assetAccountId(asset.getAssetAccountId())
                .paymentAccountId(asset.getPaymentAccountId())
                .journalEntryId(asset.getJournalEntryId())
                .status(asset.getStatus())
                .verificationMode(asset.getVerificationMode())
                .externalReference(asset.getExternalReference())
                .evidenceReference(asset.getEvidenceReference())
                .verificationNotes(asset.getVerificationNotes())
                .verifiedAt(asset.getVerifiedAt())
                .verifiedBy(asset.getVerifiedBy())
                .postedAt(asset.getPostedAt())
                .createdAt(asset.getCreatedAt())
                .createdBy(asset.getCreatedBy())
                .roomId(asset.getRoomId())
                .locationLabel(asset.getLocationLabel())
                .operationalStatus(asset.getOperationalStatus())
                .build();
    }
}
