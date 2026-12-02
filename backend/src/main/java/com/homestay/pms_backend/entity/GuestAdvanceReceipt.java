package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.AdvanceReceiptStatus;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import org.springframework.data.domain.Persistable;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "guest_advance_receipts")
@Getter
@Setter
@NoArgsConstructor
public class GuestAdvanceReceipt implements Persistable<UUID> {

    @Id
    private UUID id;

    @jakarta.persistence.Transient
    private boolean isNew = true;

    @Override
    public boolean isNew() {
        return isNew;
    }

    @Column(name = "property_id", nullable = false)
    private UUID propertyId;

    @Column(name = "folio_id", nullable = false)
    private UUID folioId;

    @Column(name = "reservation_id", nullable = false)
    private UUID reservationId;

    @Column(name = "guest_id", nullable = false)
    private UUID guestId;

    @Column(name = "receipt_number", nullable = false, length = 64)
    private String receiptNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "payment_method", nullable = false, length = 32)
    private PaymentMethod paymentMethod;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private AdvanceReceiptStatus status = AdvanceReceiptStatus.POSTED;

    @Enumerated(EnumType.STRING)
    @Column(name = "verification_mode", nullable = false, length = 32)
    private PaymentVerificationMode verificationMode = PaymentVerificationMode.MANUAL_STAFF_ATTESTATION;

    @Column(name = "debit_account_id", nullable = false)
    private UUID debitAccountId;

    @Column(name = "credit_account_id", nullable = false)
    private UUID creditAccountId;

    @Column(name = "journal_entry_id", nullable = false)
    private UUID journalEntryId;

    @Column(name = "external_reference", length = 128)
    private String externalReference;

    @Column(name = "verified_at")
    private Instant verifiedAt;

    @Column(name = "verified_by", length = 100)
    private String verifiedBy;

    @Column(name = "verification_notes", length = 255)
    private String verificationNotes;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt = Instant.now();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "created_by", nullable = false, updatable = false, length = 100)
    private String createdBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt = Instant.now();

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;
}
