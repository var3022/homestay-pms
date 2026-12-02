package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.AssetCapitalizationStatus;
import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.AssetTaxBasisStatus;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

@Getter
@Setter
@NoArgsConstructor
public class PropertyAssetPolicyCreateRequest {
    private AssetCapitalizationStatus capitalizationStatus;
    private AssetTaxBasisStatus taxBasisStatus;
    private BigDecimal capitalizationThresholdAmount;
    private String capitalizationRuleSummary;
    private String repairsVsCapitalPolicy;
    private String inServiceDatePolicy;
    private String salvageValuePolicy;
    private AssetDepreciationMethod defaultDepreciationMethod;
    private Map<FixedAssetCategory, Integer> categoryUsefulLivesMonths;
    private String supportingPolicyReference;
    private LocalDate effectiveDate;
}
