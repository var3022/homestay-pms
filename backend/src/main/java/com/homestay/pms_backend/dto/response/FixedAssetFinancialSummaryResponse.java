package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FixedAssetFinancialSummaryResponse {
    private UUID propertyId;
    private UUID fixedAssetId;
    private String assetCode;
    private String assetName;
    private BigDecimal acquisitionCost;
    private BigDecimal salvageValue;
    private BigDecimal depreciableAmount;
    private BigDecimal totalPostedDepreciation;
    private BigDecimal currentNetBookValue;
    private BigDecimal remainingDepreciableAmount;
    private LocalDate lastDepreciatedMonth;
    private Integer usefulLifeMonths;
    private AssetDepreciationMethod depreciationMethod;
    private UUID appliedAssetPolicyId;
    private Integer appliedAssetPolicyVersion;
    private UUID appliedDepreciationPolicyId;
    private Integer appliedDepreciationPolicyVersion;
    private boolean depreciationComplete;
    private boolean subledgerGlReconciled;
    private BigDecimal glAccumulatedDepreciation1590;
    private BigDecimal glDepreciationExpense5400;
}
