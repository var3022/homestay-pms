package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Public, read-only inventory summary. Does not return reservations, guest data,
 * room identifiers, allocated room numbers or financial records.
 *
 * A positive result is not a hold and must be rechecked under a transaction
 * before a reservation can be confirmed. The published site is still enquiry-only.
 */
@RestController
@RequestMapping("/api/v1/public/availability")
@ConditionalOnProperty(prefix = "public.booking", name = "availability-enabled", havingValue = "true")
public class PublicAvailabilityController {
    private static final List<ReservationStatus> BLOCKING_STATUSES =
            List.of(ReservationStatus.PENDING, ReservationStatus.CONFIRMED,
                    ReservationStatus.CHECKED_IN);

    private final PropertyRepository properties;
    private final RoomTypeRepository roomTypes;
    private final RoomRepository rooms;
    private final ReservationRoomRepository reservedRooms;
    private final String propertyCode;

    public PublicAvailabilityController(
            PropertyRepository properties,
            RoomTypeRepository roomTypes,
            RoomRepository rooms,
            ReservationRoomRepository reservedRooms,
            @Value("${public.booking.property-code:}") String propertyCode) {
        this.properties = properties;
        this.roomTypes = roomTypes;
        this.rooms = rooms;
        this.reservedRooms = reservedRooms;
        this.propertyCode = propertyCode.trim();
    }

    public record RoomAvailability(String code, String name, int baseGuests,
                                   int maxGuests, long availableUnits) {}
    public record AvailabilityResponse(LocalDate checkIn, LocalDate checkOut,
                                       boolean instantBookingEnabled,
                                       List<RoomAvailability> rooms) {}

    @GetMapping
    @Transactional(readOnly = true)
    public ResponseEntity<AvailabilityResponse> getAvailability(
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkIn,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkOut) {
        LocalDate today = LocalDate.now(Clock.system(ZoneId.of("Asia/Kolkata")));
        if (checkIn == null || checkOut == null || checkIn.isBefore(today)
                || !checkOut.isAfter(checkIn) || ChronoUnit.DAYS.between(checkIn, checkOut) > 60) {
            throw new BusinessValidationException(
                    "Choose a valid future stay of 1 to 60 nights.");
        }
        // A dedicated configured property prevents cross-property enumeration.
        if (propertyCode.isEmpty()) {
            return ResponseEntity.status(503).cacheControl(CacheControl.noStore()).build();
        }
        Property property = properties.findByCode(propertyCode).orElse(null);
        if (property == null || !property.isActive()) {
            return ResponseEntity.status(503).cacheControl(CacheControl.noStore()).build();
        }

        List<RoomAvailability> result = new ArrayList<>();
        for (RoomType type : roomTypes.findByPropertyId(property.getId())) {
            if (!type.isActive()) continue;
            long count = rooms.countByPropertyIdAndRoomTypeIdAndActiveTrueAndStatusNot(
                    property.getId(), type.getId(), RoomStatus.OUT_OF_SERVICE);
            // Count the MAXIMUM concurrent reservations per night rather than SUM
            // across the entire window (sequential stays must not be double-counted).
            long occupied = maxOverlappingUnits(
                    reservedRooms.findActiveDemandIntervals(
                            property.getId(), type.getId(), BLOCKING_STATUSES),
                    checkIn, checkOut);
            result.add(new RoomAvailability(type.getCode(), type.getName(),
                    type.getBaseOccupancy(), type.getMaxOccupancy(),
                    Math.max(0, count - occupied)));
        }
        result.sort((a,b) -> a.name().compareToIgnoreCase(b.name()));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AvailabilityResponse(checkIn, checkOut, false, result));
    }

    static long maxOverlappingUnits(List<Object[]> intervals,
                                    LocalDate checkIn, LocalDate checkOut) {
        TreeMap<LocalDate, Long> events = new TreeMap<>();
        for (Object[] row : intervals) {
            LocalDate from = (LocalDate) row[0];
            LocalDate until = (LocalDate) row[1];
            long units = ((Number) row[2]).longValue();
            LocalDate start = from.isAfter(checkIn) ? from : checkIn;
            LocalDate end = until.isBefore(checkOut) ? until : checkOut;
            if (units <= 0 || !start.isBefore(end)) continue;
            events.merge(start, units, Long::sum);
            events.merge(end, -units, Long::sum);
        }
        long active = 0, max = 0;
        for (Map.Entry<LocalDate, Long> event : events.entrySet()) {
            if (!event.getKey().isBefore(checkOut)) break;
            active += event.getValue();
            max = Math.max(max, active);
        }
        return max;
    }
}
