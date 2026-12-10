package com.homestay.pms_backend.repository;

import com.homestay.pms_backend.entity.PublicBookingHold;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PublicBookingHoldRepository extends JpaRepository<PublicBookingHold, UUID> {

    Optional<PublicBookingHold> findByPropertyIdAndQuoteId(UUID propertyId, UUID quoteId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM PublicBookingHold h WHERE h.propertyId = :propertyId AND h.quoteId = :quoteId")
    Optional<PublicBookingHold> findByPropertyIdAndQuoteIdForUpdate(
            @Param("propertyId") UUID propertyId, @Param("quoteId") UUID quoteId);

    @Query("""
        SELECT h.checkInDate, h.checkOutDate, h.quantity
        FROM PublicBookingHold h
        WHERE h.propertyId = :propertyId
          AND h.roomTypeId = :roomTypeId
          AND h.status = com.homestay.pms_backend.entity.PublicBookingHold.Status.ACTIVE
          AND h.expiresAt > :now
        """)
    List<Object[]> findActiveDemandIntervals(
            @Param("propertyId") UUID propertyId,
            @Param("roomTypeId") UUID roomTypeId,
            @Param("now") Instant now);
}
