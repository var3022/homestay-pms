package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.GuestFolio;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface GuestFolioRepository extends JpaRepository<GuestFolio, UUID> {

    Optional<GuestFolio> findByPropertyIdAndReservationId(UUID propertyId, UUID reservationId);

    Optional<GuestFolio> findByReservationId(UUID reservationId);

    Optional<GuestFolio> findByIdAndPropertyId(UUID id, UUID propertyId);

    boolean existsByPropertyIdAndReservationId(UUID propertyId, UUID reservationId);

    @Query(value = "SELECT nextval('guest_folio_number_seq')", nativeQuery = true)
    Long getNextFolioSequenceValue();
}
