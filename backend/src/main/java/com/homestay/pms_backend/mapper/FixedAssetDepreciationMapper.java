package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.FixedAssetDepreciationEntryResponse;
import com.homestay.pms_backend.dto.response.PropertyDepreciationPolicyResponse;
import com.homestay.pms_backend.entity.FixedAssetDepreciationEntry;
import com.homestay.pms_backend.entity.PropertyDepreciationPolicy;
import org.springframework.stereotype.Component;

@Component
public class FixedAssetDepreciationMapper {

    public PropertyDepreciationPolicyResponse toPolicyResponse(PropertyDepreciationPolicy policy) {
        if (policy == null) {
            return null;
        }
        return PropertyDepreciationPolicyResponse.builder()
                .id(policy.getId())
                .propertyId(policy.getPropertyId())
                .policyVersion(policy.getPolicyVersion())
                .status(policy.getStatus())
                .partialMonthConvention(policy.getPartialMonthConvention())
                .idleAssetTreatment(policy.getIdleAssetTreatment())
                .effectiveDate(policy.getEffectiveDate())
                .supportingPolicyReference(policy.getSupportingPolicyReference())
                .approvalRationale(policy.getApprovalRationale())
                .approvedBy(policy.getApprovedBy())
                .approvedAt(policy.getApprovedAt())
                .createdAt(policy.getCreatedAt())
                .build();
    }

    public FixedAssetDepreciationEntryResponse toEntryResponse(FixedAssetDepreciationEntry entry) {
        if (entry == null) {
            return null;
        }
        return FixedAssetDepreciationEntryResponse.builder()
                .id(entry.getId())
                .propertyId(entry.getPropertyId())
                .fixedAssetId(entry.getFixedAssetId())
                .depreciationMonth(entry.getDepreciationMonth())
                .accountingDate(entry.getAccountingDate())
                .accountingPeriodId(entry.getAccountingPeriodId())
                .depreciationAmount(entry.getDepreciationAmount())
                .cumulativeDepreciation(entry.getCumulativeDepreciation())
                .remainingNetBookValue(entry.getRemainingNetBookValue())
                .currency(entry.getCurrency())
                .depreciationMethod(entry.getDepreciationMethod())
                .depreciationPolicyId(entry.getDepreciationPolicyId())
                .depreciationPolicyVersion(entry.getDepreciationPolicyVersion())
                .assetPolicyId(entry.getAssetPolicyId())
                .assetPolicyVersion(entry.getAssetPolicyVersion())
                .expenseAccountId(entry.getExpenseAccountId())
                .accumDeprAccountId(entry.getAccumDeprAccountId())
                .journalEntryId(entry.getJournalEntryId())
                .status(entry.getStatus())
                .postedAt(entry.getPostedAt())
                .createdAt(entry.getCreatedAt())
                .createdBy(entry.getCreatedBy())
                .build();
    }
}
