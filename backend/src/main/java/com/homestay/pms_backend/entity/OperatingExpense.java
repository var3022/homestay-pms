package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.ExpenseSettlementStatus;
import com.homestay.pms_backend.enums.OperatingExpenseCategory;
import com.homestay.pms_backend.enums.OperatingExpenseStatus;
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
@Table(name = "operating_expenses")
@Getter
@Setter
@NoArgsConstructor
public class OperatingExpense implements Persistable<UUID> {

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

    @Column(name = "vendor_id")
    private UUID vendorId;

    @Column(name = "expense_number", nullable = false, length = 64)
    private String expenseNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "expense_category", nullable = false, length = 64)
    private OperatingExpenseCategory expenseCategory;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_type", nullable = false, length = 32)
    private ExpensePaymentType paymentType;

    @Enumerated(EnumType.STRING)
    @Column(name = "settlement_status", nullable = false, length = 32)
    private ExpenseSettlementStatus settlementStatus;

    @Column(name = "description", nullable = false, length = 500)
    private String description;

    @Column(name = "vendor_invoice_number", length = 128)
    private String vendorInvoiceNumber;

    @Column(name = "evidence_reference", nullable = false, length = 500)
    private String evidenceReference;

    @Column(name = "expense_date", nullable = false)
    private LocalDate expenseDate;

    @Column(name = "accounting_date", nullable = false)
    private LocalDate accountingDate;

    @Column(name = "amount", nullable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(name = "currency", nullable = false, length = 3)
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 32)
    private OperatingExpenseStatus status = OperatingExpenseStatus.POSTED;

    @Column(name = "classification_decision", nullable = false, length = 64)
    private String classificationDecision = "STANDARD_OPERATING_EXPENSE";

    @Column(name = "classification_rationale", length = 500)
    private String classificationRationale;

    @Column(name = "classified_by", nullable = false, length = 100)
    private String classifiedBy;

    @Column(name = "expense_account_id", nullable = false)
    private UUID expenseAccountId;

    @Column(name = "credit_account_id", nullable = false)
    private UUID creditAccountId;

    @Column(name = "journal_entry_id", nullable = false)
    private UUID journalEntryId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;

    @Column(name = "posted_at", nullable = false, updatable = false)
    private Instant postedAt;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy;
}
