package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class FixedAssetDepreciationEntryResponse {
    private UUID id;
    private UUID propertyId;
    private UUID fixedAssetId;
    private LocalDate depreciationMonth;
    private LocalDate accountingDate;
    private UUID accountingPeriodId;
    private BigDecimal depreciationAmount;
    private BigDecimal cumulativeDepreciation;
    private BigDecimal remainingNetBookValue;
    private String currency;
    private AssetDepreciationMethod depreciationMethod;
    private UUID depreciationPolicyId;
    private Integer depreciationPolicyVersion;
    private UUID assetPolicyId;
    private Integer assetPolicyVersion;
    private UUID expenseAccountId;
    private UUID accumDeprAccountId;
    private UUID journalEntryId;
    private String status;
    private Instant postedAt;
    private Instant createdAt;
    private String createdBy;
}
