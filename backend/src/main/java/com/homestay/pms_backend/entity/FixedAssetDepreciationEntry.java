package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.AssetDepreciationMethod;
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
@Table(name = "fixed_asset_depreciation_entries")
@Getter
@Setter
@NoArgsConstructor
public class FixedAssetDepreciationEntry implements Persistable<UUID> {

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

    @Column(name = "fixed_asset_id", nullable = false)
    private UUID fixedAssetId;

    @Column(name = "depreciation_month", nullable = false)
    private LocalDate depreciationMonth;

    @Column(name = "accounting_date", nullable = false)
    private LocalDate accountingDate;

    @Column(name = "accounting_period_id", nullable = false)
    private UUID accountingPeriodId;

    @Column(name = "depreciation_amount", nullable = false, precision = 19, scale = 2)
    private BigDecimal depreciationAmount;

    @Column(name = "cumulative_depreciation", nullable = false, precision = 19, scale = 2)
    private BigDecimal cumulativeDepreciation;

    @Column(name = "remaining_net_book_value", nullable = false, precision = 19, scale = 2)
    private BigDecimal remainingNetBookValue;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "depreciation_method", nullable = false, length = 32)
    private AssetDepreciationMethod depreciationMethod;

    @Column(name = "depreciation_policy_id", nullable = false)
    private UUID depreciationPolicyId;

    @Column(name = "depreciation_policy_version", nullable = false)
    private Integer depreciationPolicyVersion;

    @Column(name = "asset_policy_id", nullable = false)
    private UUID assetPolicyId;

    @Column(name = "asset_policy_version", nullable = false)
    private Integer assetPolicyVersion;

    @Column(name = "expense_account_id", nullable = false)
    private UUID expenseAccountId;

    @Column(name = "accum_depr_account_id", nullable = false)
    private UUID accumDeprAccountId;

    @Column(name = "journal_entry_id", nullable = false)
    private UUID journalEntryId;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 255)
    private String createdBy;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;
}
