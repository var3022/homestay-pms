package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.PublicBookingHold;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.PublicBookingHoldRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Internal ONLY; never expose until trusted quote issuance, guest auth, abuse
 * limits, payment verification and hold-to-reservation conversion are complete.
 * All acquisitions share the same room-type pessimistic lock with staff booking.
 */
@Service
@ConditionalOnProperty(prefix = "public.booking", name = "holds-enabled", havingValue = "true")
public class PublicBookingHoldService {
    private static final List<ReservationStatus> BLOCKING_STATUSES =
            List.of(ReservationStatus.PENDING, ReservationStatus.CONFIRMED,
                    ReservationStatus.CHECKED_IN);
    private static final ZoneId PROPERTY_ZONE = ZoneId.of("Asia/Kolkata");

    private final PublicBookingHoldRepository holds;
    private final ReservationRoomRepository reservations;
    private final RoomTypeRepository types;
    private final RoomRepository rooms;
    private final PublicBookingQuoteSigner signer;
    private final Clock clock;

    @Autowired
    public PublicBookingHoldService(
            PublicBookingHoldRepository holds, ReservationRoomRepository reservations,
            RoomTypeRepository types, RoomRepository rooms,
            PublicBookingQuoteSigner signer) {
        this(holds, reservations, types, rooms, signer, Clock.systemUTC());
    }

    PublicBookingHoldService(
            PublicBookingHoldRepository holds, ReservationRoomRepository reservations,
            RoomTypeRepository types, RoomRepository rooms,
            PublicBookingQuoteSigner signer, Clock clock) {
        this.holds = holds;
        this.reservations = reservations;
        this.types = types;
        this.rooms = rooms;
        this.signer = signer;
        this.clock = clock;
    }

    @Transactional
    public PublicBookingHold hold(String signedQuote, UUID configuredPropertyId) {
        var quote = signer.verify(signedQuote, configuredPropertyId);
        Instant now = clock.instant();
        LocalDate today = LocalDate.now(clock.withZone(PROPERTY_ZONE));
        if (quote.checkIn().isBefore(today)
                || ChronoUnit.DAYS.between(quote.checkIn(), quote.checkOut()) > 60) {
            throw new BusinessValidationException("Booking dates are no longer eligible.");
        }

        // Serialize all booking attempts and staff reservations for this room type.
        RoomType type = types.findByIdForUpdate(quote.roomTypeId())
                .orElseThrow(() -> new BusinessValidationException("Room category unavailable."));
        if (!type.isActive() || !type.getPropertyId().equals(configuredPropertyId)) {
            throw new BusinessValidationException("Room category is unavailable for this property.");
        }
        var existing = holds.findByPropertyIdAndQuoteIdForUpdate(
                configuredPropertyId, quote.quoteId());
        if (existing.isPresent()) {
            PublicBookingHold prior = existing.get();
            if (prior.getStatus() != PublicBookingHold.Status.ACTIVE
                    || !prior.getExpiresAt().isAfter(now)
                    || !prior.getRoomTypeId().equals(quote.roomTypeId())
                    || !prior.getCheckInDate().equals(quote.checkIn())
                    || !prior.getCheckOutDate().equals(quote.checkOut())
                    || prior.getQuantity() != quote.roomQuantity()
                    || !prior.getExpiresAt().equals(quote.expiresAt())) {
                throw new BusinessValidationException("Booking hold cannot be reused or extended.");
            }
            return prior;
        }

        long roomCapacity = rooms.countByPropertyIdAndRoomTypeIdAndActiveTrueAndStatusNot(
                configuredPropertyId, quote.roomTypeId(), RoomStatus.OUT_OF_SERVICE);
        List<Object[]> demand = new ArrayList<>(reservations.findActiveDemandIntervals(
                configuredPropertyId, quote.roomTypeId(), BLOCKING_STATUSES));
        demand.addAll(holds.findActiveDemandIntervals(
                configuredPropertyId, quote.roomTypeId(), now));
        long occupied = RoomInventoryCalculator.maxOverlappingUnits(
                demand, quote.checkIn(), quote.checkOut());
        if (quote.roomQuantity() > roomCapacity - occupied) {
            throw new BusinessValidationException("No room remains available for the selected dates.");
        }

        PublicBookingHold created = new PublicBookingHold();
        created.setPropertyId(configuredPropertyId);
        created.setRoomTypeId(quote.roomTypeId());
        created.setQuoteId(quote.quoteId());
        created.setCheckInDate(quote.checkIn());
        created.setCheckOutDate(quote.checkOut());
        created.setQuantity(quote.roomQuantity());
        created.setExpiresAt(quote.expiresAt());
        created.setStatus(PublicBookingHold.Status.ACTIVE);
        return holds.saveAndFlush(created);
    }

    /**
     * Internal release only. Expired holds are automatically excluded by
     * active-demand queries without requiring a background cleanup task.
     */
    @Transactional
    public void release(String signedQuote, UUID configuredPropertyId) {
        var quote = signer.verify(signedQuote, configuredPropertyId);
        types.findByIdForUpdate(quote.roomTypeId())
                .orElseThrow(() -> new BusinessValidationException("Room category unavailable."));
        holds.findByPropertyIdAndQuoteIdForUpdate(
                configuredPropertyId, quote.quoteId()).ifPresent(hold -> {
            if (hold.getStatus() == PublicBookingHold.Status.ACTIVE) {
                hold.setStatus(PublicBookingHold.Status.RELEASED);
                holds.save(hold);
            }
        });
    }
}
