package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.FolioStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "guest_folios")
@Getter
@Setter
@NoArgsConstructor
public class GuestFolio {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(name = "property_id", nullable = false)
    private UUID propertyId;

    @Column(name = "reservation_id", nullable = false)
    private UUID reservationId;

    @Column(name = "guest_id", nullable = false)
    private UUID guestId;

    @Column(name = "folio_number", nullable = false, length = 64)
    private String folioNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private FolioStatus status = FolioStatus.OPEN;

    @Column(nullable = false, length = 3)
    private String currency = "INR";

    @Column(name = "estimated_charges", nullable = false, precision = 18, scale = 2)
    private BigDecimal estimatedCharges = BigDecimal.ZERO.setScale(2);

    @Column(name = "posted_charges", nullable = false, precision = 18, scale = 2)
    private BigDecimal postedCharges = BigDecimal.ZERO.setScale(2);

    @Column(name = "posted_payments", nullable = false, precision = 18, scale = 2)
    private BigDecimal postedPayments = BigDecimal.ZERO.setScale(2);

    @Column(name = "posted_balance", nullable = false, precision = 18, scale = 2)
    private BigDecimal postedBalance = BigDecimal.ZERO.setScale(2);

    @Column(name = "opened_at", nullable = false)
    private Instant openedAt = Instant.now();

    @Column(name = "closed_at")
    private Instant closedAt;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy = "SYSTEM";

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy = "SYSTEM";

    @Version
    @Column(nullable = false)
    private Long version = 0L;
}
