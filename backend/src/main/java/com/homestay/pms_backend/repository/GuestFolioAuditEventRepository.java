package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.GuestFolioAuditEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.UUID;

@Repository
public interface GuestFolioAuditEventRepository extends JpaRepository<GuestFolioAuditEvent, UUID> {

    List<GuestFolioAuditEvent> findByPropertyIdAndFolioIdOrderByPerformedAtAsc(UUID propertyId, UUID folioId);
}
