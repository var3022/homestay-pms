package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.DepreciationPolicyStatus;
import com.homestay.pms_backend.enums.IdleAssetDepreciationTreatment;
import com.homestay.pms_backend.enums.PartialMonthConvention;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Immutable
@Table(name = "property_depreciation_policies")
@Getter
@Setter
@NoArgsConstructor
public class PropertyDepreciationPolicy implements Persistable<UUID> {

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
    @Column(name = "status", nullable = false, length = 32)
    private DepreciationPolicyStatus status;

    @Enumerated(EnumType.STRING)
    @Column(name = "partial_month_convention", nullable = false, length = 40)
    private PartialMonthConvention partialMonthConvention;

    @Enumerated(EnumType.STRING)
    @Column(name = "idle_asset_treatment", nullable = false, length = 40)
    private IdleAssetDepreciationTreatment idleAssetTreatment;

    @Column(name = "effective_date", nullable = false)
    private LocalDate effectiveDate;

    @Column(name = "supporting_policy_reference", nullable = false, length = 255)
    private String supportingPolicyReference;

    @Column(name = "approval_rationale", nullable = false, columnDefinition = "TEXT")
    private String approvalRationale;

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
