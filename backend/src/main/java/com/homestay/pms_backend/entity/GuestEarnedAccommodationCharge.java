package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.EarnedChargeStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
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
@Table(name = "guest_earned_accommodation_charges")
@Getter
@Setter
@NoArgsConstructor
public class GuestEarnedAccommodationCharge implements Persistable<UUID> {

    @Id
    private UUID id;

    @Transient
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

    @Column(name = "reservation_room_id", nullable = false)
    private UUID reservationRoomId;

    @Column(name = "room_assignment_id", nullable = false)
    private UUID roomAssignmentId;

    @Column(name = "room_id", nullable = false)
    private UUID roomId;

    @Column(name = "service_date", nullable = false)
    private LocalDate serviceDate;

    @Column(name = "charge_number", nullable = false, length = 64)
    private String chargeNumber;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, length = 3)
    private String currency = "INR";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private EarnedChargeStatus status = EarnedChargeStatus.POSTED;

    @Column(name = "debit_account_id", nullable = false)
    private UUID debitAccountId;

    @Column(name = "credit_account_id", nullable = false)
    private UUID creditAccountId;

    @Column(name = "journal_entry_id", nullable = false)
    private UUID journalEntryId;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;

    @Column(name = "posted_at", nullable = false)
    private Instant postedAt = Instant.now();

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt = Instant.now();

    @Column(name = "created_by", nullable = false, updatable = false, length = 100)
    private String createdBy;
}
