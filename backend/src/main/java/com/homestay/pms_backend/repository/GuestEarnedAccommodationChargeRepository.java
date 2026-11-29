package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.GuestEarnedAccommodationCharge;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface GuestEarnedAccommodationChargeRepository extends JpaRepository<GuestEarnedAccommodationCharge, UUID> {

    List<GuestEarnedAccommodationCharge> findByPropertyIdAndFolioIdOrderByServiceDateAsc(UUID propertyId, UUID folioId);

    List<GuestEarnedAccommodationCharge> findByPropertyIdAndReservationIdOrderByServiceDateAsc(UUID propertyId, UUID reservationId);

    List<GuestEarnedAccommodationCharge> findByPropertyIdAndIdempotencyKey(UUID propertyId, String idempotencyKey);

    Optional<GuestEarnedAccommodationCharge> findByPropertyIdAndRoomAssignmentIdAndServiceDate(
            UUID propertyId, UUID roomAssignmentId, LocalDate serviceDate
    );

    boolean existsByPropertyIdAndRoomAssignmentIdAndServiceDate(
            UUID propertyId, UUID roomAssignmentId, LocalDate serviceDate
    );

    boolean existsByPropertyIdAndRoomIdAndServiceDate(
            UUID propertyId, UUID roomId, LocalDate serviceDate
    );

    long countByReservationRoomIdAndServiceDate(
            UUID reservationRoomId, LocalDate serviceDate
    );

    @Query(value = "SELECT nextval('guest_earned_charge_number_seq')", nativeQuery = true)
    Long getNextChargeSequenceValue();

    @Query(value = "SELECT nextval('finance_journal_entry_number_seq')", nativeQuery = true)
    Long getNextJournalSequenceValue();
}
