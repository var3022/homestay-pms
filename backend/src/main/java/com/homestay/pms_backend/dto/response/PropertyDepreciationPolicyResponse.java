package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.DepreciationPolicyStatus;
import com.homestay.pms_backend.enums.IdleAssetDepreciationTreatment;
import com.homestay.pms_backend.enums.PartialMonthConvention;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PropertyDepreciationPolicyResponse {
    private UUID id;
    private UUID propertyId;
    private Integer policyVersion;
    private DepreciationPolicyStatus status;
    private PartialMonthConvention partialMonthConvention;
    private IdleAssetDepreciationTreatment idleAssetTreatment;
    private LocalDate effectiveDate;
    private String supportingPolicyReference;
    private String approvalRationale;
    private String approvedBy;
    private Instant approvedAt;
    private Instant createdAt;
}
