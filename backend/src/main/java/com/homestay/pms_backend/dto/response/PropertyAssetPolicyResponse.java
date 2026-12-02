package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.AssetCapitalizationStatus;
import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.AssetTaxBasisStatus;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class PropertyAssetPolicyResponse {
    private UUID id;
    private UUID propertyId;
    private Integer policyVersion;
    private AssetCapitalizationStatus capitalizationStatus;
    private AssetTaxBasisStatus taxBasisStatus;
    private BigDecimal capitalizationThresholdAmount;
    private String capitalizationRuleSummary;
    private String repairsVsCapitalPolicy;
    private String inServiceDatePolicy;
    private String salvageValuePolicy;
    private AssetDepreciationMethod defaultDepreciationMethod;
    private Map<String, Integer> categoryUsefulLivesMonths;
    private String supportingPolicyReference;
    private LocalDate effectiveDate;
    private String approvedBy;
    private Instant approvedAt;
    private Instant createdAt;
}
