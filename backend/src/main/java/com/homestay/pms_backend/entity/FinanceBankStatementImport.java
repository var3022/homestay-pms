package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.StatementImportSource;
import com.homestay.pms_backend.enums.StatementImportStatus;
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
@Table(name = "finance_bank_statement_imports")
@Getter
@Setter
@NoArgsConstructor
public class FinanceBankStatementImport implements Persistable<UUID> {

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

    @Enumerated(EnumType.STRING)
    @Column(name = "import_source", nullable = false, length = 20, updatable = false)
    private StatementImportSource importSource;

    @Column(name = "statement_from", nullable = false, updatable = false)
    private LocalDate statementFrom;

    @Column(name = "statement_to", nullable = false, updatable = false)
    private LocalDate statementTo;

    @Column(name = "currency", nullable = false, length = 3, updatable = false)
    private String currency;

    @Column(name = "opening_balance", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal openingBalance;

    @Column(name = "closing_balance", nullable = false, precision = 18, scale = 2, updatable = false)
    private BigDecimal closingBalance;

    @Column(name = "source_file_name", length = 255, updatable = false)
    private String sourceFileName;

    @Column(name = "source_file_sha256", length = 64, updatable = false)
    private String sourceFileSha256;

    @Column(name = "idempotency_key", nullable = false, length = 128, updatable = false)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64, updatable = false)
    private String requestFingerprint;

    @Column(name = "line_count", nullable = false, updatable = false)
    private int lineCount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private StatementImportStatus status = StatementImportStatus.DRAFT;

    @Column(name = "superseded_by_import_id")
    private UUID supersededByImportId;

    @Column(name = "imported_by", nullable = false, length = 100, updatable = false)
    private String importedBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "sealed_at")
    private Instant sealedAt;

    @Column(name = "voided_at")
    private Instant voidedAt;

    @Column(name = "voided_by", length = 100)
    private String voidedBy;

    @Column(name = "void_reason", length = 255)
    private String voidReason;
}
