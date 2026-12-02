package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.RoomAssignmentAuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface RoomAssignmentAuditEventRepository
        extends JpaRepository<RoomAssignmentAuditEvent, UUID> {

    Optional<RoomAssignmentAuditEvent> findByPropertyIdAndIdempotencyKey(
            UUID propertyId,
            String idempotencyKey
    );

    List<RoomAssignmentAuditEvent> findByReservationIdOrderByCreatedAtAsc(
            UUID reservationId
    );
}
