package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.FixedAssetAcquisitionMethod;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import com.homestay.pms_backend.enums.FixedAssetOperationalStatus;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Immutable
@Table(name = "fixed_assets")
@Getter
@Setter
@NoArgsConstructor
public class FixedAsset implements Persistable<UUID> {

    @Id
    private UUID id;

    @Transient
    private boolean isNew = true;

    @Override
    public boolean isNew() {
        return isNew;
    }

    @PostLoad
    @PrePersist
    void trackState() {
        this.isNew = false;
    }

    @Column(name = "property_id", nullable = false)
    private UUID propertyId;

    @Column(name = "asset_code", nullable = false, length = 64)
    private String assetCode;

    @Column(name = "asset_name", nullable = false, length = 150)
    private String assetName;

    @Enumerated(EnumType.STRING)
    @Column(name = "asset_category", nullable = false, length = 50)
    private FixedAssetCategory assetCategory;

    @Column(name = "description", nullable = false, columnDefinition = "TEXT")
    private String description;

    @Enumerated(EnumType.STRING)
    @Column(name = "acquisition_method", nullable = false, length = 32)
    private FixedAssetAcquisitionMethod acquisitionMethod;

    @Column(name = "acquisition_date", nullable = false)
    private LocalDate acquisitionDate;

    @Column(name = "in_service_date", nullable = false)
    private LocalDate inServiceDate;

    @Column(name = "accounting_date", nullable = false)
    private LocalDate accountingDate;

    @Column(name = "acquisition_cost", nullable = false, precision = 19, scale = 2)
    private BigDecimal acquisitionCost;

    @Column(name = "salvage_value", nullable = false, precision = 19, scale = 2)
    private BigDecimal salvageValue;

    @Column(name = "useful_life_months", nullable = false)
    private Integer usefulLifeMonths;

    @Enumerated(EnumType.STRING)
    @Column(name = "depreciation_method", nullable = false, length = 32)
    private AssetDepreciationMethod depreciationMethod;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Column(name = "vendor_id")
    private UUID vendorId;

    @Column(name = "policy_id", nullable = false)
    private UUID policyId;

    @Column(name = "policy_version", nullable = false)
    private Integer policyVersion;

    @Column(name = "asset_account_id", nullable = false)
    private UUID assetAccountId;

    @Column(name = "payment_account_id", nullable = false)
    private UUID paymentAccountId;

    @Column(name = "journal_entry_id", nullable = false)
    private UUID journalEntryId;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_mode", nullable = false, length = 40)
    private PaymentVerificationMode verificationMode;

    @Column(name = "external_reference", length = 128)
    private String externalReference;

    @Column(name = "evidence_reference", nullable = false, length = 255)
    private String evidenceReference;

    @Column(name = "verification_notes", nullable = false, length = 500)
    private String verificationNotes;

    @Column(name = "verified_at", nullable = false)
    private Instant verifiedAt;

    @Column(name = "verified_by", nullable = false, length = 255)
    private String verifiedBy;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 255)
    private String createdBy;

    @Column(name = "room_id")
    private UUID roomId;

    @Column(name = "location_label", length = 120)
    private String locationLabel;

    @Enumerated(EnumType.STRING)
    @Column(name = "operational_status", nullable = false, length = 32)
    private FixedAssetOperationalStatus operationalStatus;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;
}
