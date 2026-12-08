package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.StatementLineDirection;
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
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "finance_bank_statement_lines")
@Getter
@Setter
@NoArgsConstructor
public class FinanceBankStatementLine implements Persistable<UUID> {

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

    @Column(name = "import_batch_id", nullable = false, updatable = false)
    private UUID importBatchId;

    @Column(name = "line_sequence", nullable = false, updatable = false)
    private int lineSequence;

    @Column(name = "transaction_date", nullable = false, updatable = false)
    private LocalDate transactionDate;

    @Column(name = "value_date", nullable = false, updatable = false)
    private LocalDate valueDate;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false, length = 10, updatable = false)
    private StatementLineDirection direction;

    @Column(name = "amount", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal amount;

    @Column(name = "bank_reference", length = 120, updatable = false)
    private String bankReference;

    @Column(name = "narration", nullable = false, length = 500, updatable = false)
    private String narration;

    @Column(name = "running_statement_balance", precision = 18, scale = 2, updatable = false)
    private BigDecimal runningStatementBalance;

    @Column(name = "row_fingerprint", nullable = false, length = 64, updatable = false)
    private String rowFingerprint;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
