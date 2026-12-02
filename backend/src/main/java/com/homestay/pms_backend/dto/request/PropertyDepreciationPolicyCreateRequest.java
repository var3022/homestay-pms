package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.DepreciationPolicyStatus;
import com.homestay.pms_backend.enums.IdleAssetDepreciationTreatment;
import com.homestay.pms_backend.enums.PartialMonthConvention;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
public class PropertyDepreciationPolicyCreateRequest {
    private DepreciationPolicyStatus status;
    private PartialMonthConvention partialMonthConvention;
    private IdleAssetDepreciationTreatment idleAssetTreatment;
    private LocalDate effectiveDate;
    private String supportingPolicyReference;
    private String approvalRationale;
}
