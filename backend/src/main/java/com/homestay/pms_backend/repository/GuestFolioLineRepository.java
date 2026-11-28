package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.GuestFolioLine;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GuestFolioLineRepository extends JpaRepository<GuestFolioLine, UUID> {

    List<GuestFolioLine> findByPropertyIdAndFolioIdOrderByLineNumberAsc(UUID propertyId, UUID folioId);

    List<GuestFolioLine> findByFolioIdOrderByLineNumberAsc(UUID folioId);

    Optional<GuestFolioLine> findByIdAndPropertyId(UUID id, UUID propertyId);

    @Query("SELECT COALESCE(MAX(l.lineNumber), 0) FROM GuestFolioLine l WHERE l.folioId = :folioId")
    int findMaxLineNumberByFolioId(@Param("folioId") UUID folioId);
}
