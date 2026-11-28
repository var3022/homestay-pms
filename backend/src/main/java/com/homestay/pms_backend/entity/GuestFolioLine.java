package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.FolioLineStatus;
import com.homestay.pms_backend.enums.FolioLineType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;
import org.hibernate.annotations.UuidGenerator;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "guest_folio_lines")
@Getter
@Setter
@NoArgsConstructor
public class GuestFolioLine {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(name = "property_id", nullable = false, updatable = false)
    private UUID propertyId;

    @Column(name = "folio_id", nullable = false, updatable = false)
    private UUID folioId;

    @Column(name = "reservation_room_id")
    private UUID reservationRoomId;

    @Column(name = "line_number", nullable = false, updatable = false)
    private int lineNumber;

    @Enumerated(EnumType.STRING)
    @Column(name = "line_type", nullable = false, length = 32)
    private FolioLineType lineType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 32)
    private FolioLineStatus status = FolioLineStatus.DRAFT;

    @Column(name = "charge_date", nullable = false)
    private LocalDate chargeDate;

    @Column(nullable = false, length = 255)
    private String description;

    @Column(name = "unit_price", nullable = false, precision = 18, scale = 2)
    private BigDecimal unitPrice;

    @Column(nullable = false)
    private int quantity = 1;

    @Column(nullable = false, precision = 18, scale = 2)
    private BigDecimal amount;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "created_by", nullable = false, length = 100, updatable = false)
    private String createdBy;

    @UpdateTimestamp
    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "updated_by", nullable = false, length = 100)
    private String updatedBy;
}
