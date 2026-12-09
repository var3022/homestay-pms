package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.ReconciliationMatchStatus;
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
import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "finance_bank_reconciliation_matches")
@Getter
@Setter
@NoArgsConstructor
public class FinanceBankReconciliationMatch implements Persistable<UUID> {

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

    @Column(name = "property_id", nullable = false, updatable = false)
    private UUID propertyId;

    @Column(name = "bank_account_id", nullable = false, updatable = false)
    private UUID bankAccountId;

    @Column(name = "gl_account_id", nullable = false, updatable = false)
    private UUID glAccountId;

    @Column(name = "statement_line_id", nullable = false, updatable = false)
    private UUID statementLineId;

    @Column(name = "journal_line_id", nullable = false, updatable = false)
    private UUID journalLineId;

    @Column(name = "matched_amount", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal matchedAmount;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private ReconciliationMatchStatus status = ReconciliationMatchStatus.DRAFT_CONFIRMED;

    @Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;

    @Column(name = "match_notes", length = 255, updatable = false)
    private String matchNotes;

    @Column(name = "confirmed_by", nullable = false, length = 100, updatable = false)
    private String confirmedBy;

    @Column(name = "confirmed_at", nullable = false, updatable = false)
    private Instant confirmedAt;

    @Column(name = "unmatched_by", length = 100)
    private String unmatchedBy;

    @Column(name = "unmatched_at")
    private Instant unmatchedAt;

    @Column(name = "unmatch_reason", length = 255)
    private String unmatchReason;

    @Column(name = "finalized_at", updatable = false)
    private Instant finalizedAt;
}
