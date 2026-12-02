package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.FixedAssetAcquisitionMethod;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FixedAssetCreateRequest {
    private String assetName;
    private FixedAssetCategory assetCategory;
    private String description;
    private FixedAssetAcquisitionMethod acquisitionMethod;
    private LocalDate acquisitionDate;
    private LocalDate inServiceDate;
    private LocalDate accountingDate;
    private BigDecimal acquisitionCost;
    private BigDecimal salvageValue;
    private Integer usefulLifeMonths;
    private AssetDepreciationMethod depreciationMethod;
    private String currency;
    private UUID vendorId;
    private UUID roomId;
    private String locationLabel;
    private String externalReference;
    private String evidenceReference;
    private Boolean cashDisbursementAcknowledged;
    private Boolean bankDebitVerified;
    private String verificationNotes;
}
