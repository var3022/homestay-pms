package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.FixedAssetAcquisitionMethod;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import com.homestay.pms_backend.enums.FixedAssetOperationalStatus;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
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
public class FixedAssetResponse {
    private UUID id;
    private UUID propertyId;
    private String assetCode;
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
    private UUID policyId;
    private Integer policyVersion;
    private UUID assetAccountId;
    private UUID paymentAccountId;
    private UUID journalEntryId;
    private String status;
    private PaymentVerificationMode verificationMode;
    private String externalReference;
    private String evidenceReference;
    private String verificationNotes;
    private Instant verifiedAt;
    private String verifiedBy;
    private Instant postedAt;
    private Instant createdAt;
    private String createdBy;
    private UUID roomId;
    private String locationLabel;
    private FixedAssetOperationalStatus operationalStatus;
}
