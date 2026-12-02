package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.AssetCapitalizationStatus;
import com.homestay.pms_backend.enums.AssetDepreciationMethod;
import com.homestay.pms_backend.enums.AssetTaxBasisStatus;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Map;
import java.util.UUID;

@Entity
@Table(name = "property_asset_policies")
@Getter
@Setter
@NoArgsConstructor
public class PropertyAssetPolicy implements Persistable<UUID> {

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

    @Column(name = "policy_version", nullable = false)
    private Integer policyVersion;

    @Enumerated(EnumType.STRING)
    @Column(name = "capitalization_status", nullable = false, length = 40)
    private AssetCapitalizationStatus capitalizationStatus;

    @Enumerated(EnumType.STRING)
    @Column(name = "tax_basis_status", nullable = false, length = 40)
    private AssetTaxBasisStatus taxBasisStatus;

    @Column(name = "capitalization_threshold_amount", precision = 19, scale = 2)
    private BigDecimal capitalizationThresholdAmount;

    @Column(name = "capitalization_rule_summary", nullable = false, columnDefinition = "TEXT")
    private String capitalizationRuleSummary;

    @Column(name = "repairs_vs_capital_policy", nullable = false, columnDefinition = "TEXT")
    private String repairsVsCapitalPolicy;

    @Column(name = "in_service_date_policy", nullable = false, columnDefinition = "TEXT")
    private String inServiceDatePolicy;

    @Column(name = "salvage_value_policy", nullable = false, columnDefinition = "TEXT")
    private String salvageValuePolicy;

    @Enumerated(EnumType.STRING)
    @Column(name = "default_depreciation_method", nullable = false, length = 32)
    private AssetDepreciationMethod defaultDepreciationMethod;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "category_useful_lives_json", nullable = false, columnDefinition = "jsonb")
    private Map<String, Integer> categoryUsefulLivesJson;

    @Column(name = "supporting_policy_reference", nullable = false, length = 255)
    private String supportingPolicyReference;

    @Column(name = "effective_date", nullable = false)
    private LocalDate effectiveDate;

    @Column(name = "approved_by", nullable = false, length = 255)
    private String approvedBy;

    @Column(name = "approved_at", nullable = false)
    private Instant approvedAt;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;
}
