package com.homestay.pms_backend.entity;

import com.homestay.pms_backend.enums.FolioAuditAction;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "guest_folio_audit_events")
@Getter
@Setter
@NoArgsConstructor
public class GuestFolioAuditEvent {

    @Id
    @UuidGenerator
    private UUID id;

    @Column(name = "property_id", nullable = false, updatable = false)
    private UUID propertyId;

    @Column(name = "folio_id", nullable = false, updatable = false)
    private UUID folioId;

    @Column(name = "actor_id", nullable = false, length = 100, updatable = false)
    private String actorId;

    @Enumerated(EnumType.STRING)
    @Column(name = "action_type", nullable = false, length = 50, updatable = false)
    private FolioAuditAction actionType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "payload", nullable = false, columnDefinition = "jsonb", updatable = false)
    private String payload;

    @CreationTimestamp
    @Column(name = "performed_at", nullable = false, updatable = false)
    private Instant performedAt = Instant.now();

    public GuestFolioAuditEvent(UUID propertyId, UUID folioId, String actorId, FolioAuditAction actionType, String payload) {
        this.propertyId = propertyId;
        this.folioId = folioId;
        this.actorId = actorId;
        this.actionType = actionType;
        this.payload = payload;
        this.performedAt = Instant.now();
    }
}
