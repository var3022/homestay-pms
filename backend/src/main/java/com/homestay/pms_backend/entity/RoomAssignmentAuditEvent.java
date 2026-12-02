package com.homestay.pms_backend.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name = "room_assignment_audit_events")
@Getter
@Setter
@NoArgsConstructor
public class RoomAssignmentAuditEvent {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(name = "property_id", nullable = false)
    private UUID propertyId;

    @Column(name = "reservation_id", nullable = false)
    private UUID reservationId;

    @Column(name = "reservation_room_id", nullable = false)
    private UUID reservationRoomId;

    @Column(name = "old_assignment_id", nullable = false)
    private UUID oldAssignmentId;

    @Column(name = "new_assignment_id", nullable = false)
    private UUID newAssignmentId;

    @Column(name = "old_room_id", nullable = false)
    private UUID oldRoomId;

    @Column(name = "new_room_id", nullable = false)
    private UUID newRoomId;

    @Column(name = "assigned_from", nullable = false)
    private LocalDate assignedFrom;

    @Column(name = "assigned_until", nullable = false)
    private LocalDate assignedUntil;

    @Column(name = "performed_by_staff_user_id")
    private UUID performedByStaffUserId;

    @Column(name = "performed_by_label", nullable = false, length = 100)
    private String performedByLabel;

    @Column(name = "idempotency_key", nullable = false, length = 128)
    private String idempotencyKey;

    @JdbcTypeCode(SqlTypes.CHAR)
    @Column(name = "request_fingerprint", nullable = false, length = 64)
    private String requestFingerprint;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;
}
