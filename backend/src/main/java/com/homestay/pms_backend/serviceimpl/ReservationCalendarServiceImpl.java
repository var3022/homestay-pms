package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.ReservationCalendarResponse;
import com.homestay.pms_backend.dto.ReservationCalendarResponse.CalendarAssignedBlock;
import com.homestay.pms_backend.dto.ReservationCalendarResponse.CalendarRoom;
import com.homestay.pms_backend.dto.ReservationCalendarResponse.UnassignedBooking;
import com.homestay.pms_backend.dto.ReservationCalendarResponse.UncoveredDateRange;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.authorization.ReservationAuthorizationGuard;
import com.homestay.pms_backend.service.ReservationCalendarService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional(readOnly = true)
public class ReservationCalendarServiceImpl implements ReservationCalendarService {

    public static final int MAX_RANGE_DAYS = 62;

    private final ReservationAuthorizationGuard reservationAuthorizationGuard;
    private final PropertyRepository propertyRepository;
    private final JdbcTemplate jdbcTemplate;

    public ReservationCalendarServiceImpl(
            ReservationAuthorizationGuard reservationAuthorizationGuard,
            PropertyRepository propertyRepository,
            JdbcTemplate jdbcTemplate
    ) {
        this.reservationAuthorizationGuard = reservationAuthorizationGuard;
        this.propertyRepository = propertyRepository;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Override
    public ReservationCalendarResponse getCalendar(UUID propertyId, LocalDate startDate, LocalDate endDate) {
        if (propertyId == null) {
            throw new BusinessValidationException("propertyId is required.");
        }
        if (startDate == null || endDate == null) {
            throw new BusinessValidationException("startDate and endDate are required.");
        }
        if (endDate.isBefore(startDate)) {
            throw new BusinessValidationException("endDate must not be before startDate.");
        }
        long inclusiveDays = ChronoUnit.DAYS.between(startDate, endDate) + 1;
        if (inclusiveDays > MAX_RANGE_DAYS) {
            throw new BusinessValidationException(
                    "Date range must not exceed " + MAX_RANGE_DAYS + " inclusive days."
            );
        }

        reservationAuthorizationGuard.requirePropertyExistenceAndAccess(
                propertyId,
                StaffOperation.RESERVATION_READ
        );

        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found: " + propertyId));

        String timezone = property.getTimezone();
        LocalDate propertyToday = LocalDate.now(ZoneId.of(timezone));
        LocalDate endDateExclusive = endDate.plusDays(1);

        List<RoomRow> roomRows = fetchRooms(propertyId);
        List<AssignedBlockRow> assignmentRows = fetchOverlappingAssignments(propertyId, startDate, endDateExclusive);
        List<ActiveReservationRoomRow> activeReservationRoomRows = fetchActiveReservationRooms(
                propertyId,
                startDate,
                endDateExclusive
        );

        Map<UUID, List<CalendarAssignedBlock>> blocksByRoomId = new HashMap<>();
        Map<UUID, List<AssignedBlockRow>> assignmentsByReservationRoomId = new HashMap<>();

        for (AssignedBlockRow row : assignmentRows) {
            assignmentsByReservationRoomId
                    .computeIfAbsent(row.reservationRoomId(), ignored -> new ArrayList<>())
                    .add(row);

            if (row.reservationStatus() == ReservationStatus.CANCELLED
                    || row.reservationStatus() == ReservationStatus.NO_SHOW) {
                continue;
            }

            boolean occupyingInventory = row.reservationStatus() == ReservationStatus.PENDING
                    || row.reservationStatus() == ReservationStatus.CONFIRMED
                    || row.reservationStatus() == ReservationStatus.CHECKED_IN;

            blocksByRoomId
                    .computeIfAbsent(row.roomId(), ignored -> new ArrayList<>())
                    .add(new CalendarAssignedBlock(
                            row.assignmentId(),
                            row.reservationId(),
                            row.reservationRoomId(),
                            row.guestId(),
                            row.guestDisplayName(),
                            row.assignedFrom(),
                            row.assignedUntil(),
                            row.checkInDate(),
                            row.checkOutDate(),
                            row.reservationStatus(),
                            row.bookingSourceName(),
                            occupyingInventory
                    ));
        }

        List<CalendarRoom> rooms = new ArrayList<>(roomRows.size());
        for (RoomRow room : roomRows) {
            List<CalendarAssignedBlock> roomBlocks = blocksByRoomId.getOrDefault(room.id(), List.of());
            rooms.add(new CalendarRoom(
                    room.id(),
                    room.roomNumber(),
                    room.name(),
                    room.floor(),
                    room.roomTypeId(),
                    room.roomTypeName(),
                    room.roomTypeCode(),
                    room.status(),
                    room.housekeepingStatus(),
                    room.active(),
                    roomBlocks
            ));
        }

        List<UnassignedBooking> unassignedBookings = new ArrayList<>();
        for (ActiveReservationRoomRow activeRow : activeReservationRoomRows) {
            List<AssignedBlockRow> assignments = assignmentsByReservationRoomId.getOrDefault(
                    activeRow.reservationRoomId(),
                    List.of()
            );
            List<UncoveredDateRange> uncoveredRanges = computeUncoveredRanges(
                    activeRow.checkInDate(),
                    activeRow.checkOutDate(),
                    startDate,
                    endDateExclusive,
                    activeRow.activeQuantity(),
                    assignments
            );
            if (!uncoveredRanges.isEmpty()) {
                unassignedBookings.add(new UnassignedBooking(
                        activeRow.reservationId(),
                        activeRow.reservationRoomId(),
                        activeRow.guestId(),
                        activeRow.guestDisplayName(),
                        activeRow.roomTypeId(),
                        activeRow.roomTypeName(),
                        activeRow.checkInDate(),
                        activeRow.checkOutDate(),
                        activeRow.activeQuantity(),
                        activeRow.reservationStatus(),
                        activeRow.bookingSourceName(),
                        uncoveredRanges
                ));
            }
        }

        return new ReservationCalendarResponse(
                propertyId,
                startDate,
                endDate,
                propertyToday,
                timezone,
                rooms,
                unassignedBookings
        );
    }

    private List<RoomRow> fetchRooms(UUID propertyId) {
        String sql = """
                SELECT r.id,
                       r.room_number,
                       r.name,
                       r.floor,
                       r.room_type_id,
                       rt.name AS room_type_name,
                       rt.code AS room_type_code,
                       r.status,
                       r.housekeeping_status,
                       r.is_active
                FROM rooms r
                JOIN room_types rt ON rt.id = r.room_type_id
                WHERE r.property_id = ?
                ORDER BY r.room_number ASC, r.id ASC
                """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new RoomRow(
                        rs.getObject("id", UUID.class),
                        rs.getString("room_number"),
                        rs.getString("name"),
                        rs.getString("floor"),
                        rs.getObject("room_type_id", UUID.class),
                        rs.getString("room_type_name"),
                        rs.getString("room_type_code"),
                        RoomStatus.valueOf(rs.getString("status")),
                        HousekeepingStatus.valueOf(rs.getString("housekeeping_status")),
                        rs.getBoolean("is_active")
                ),
                propertyId
        );
    }

    private List<AssignedBlockRow> fetchOverlappingAssignments(
            UUID propertyId,
            LocalDate startDate,
            LocalDate endDateExclusive
    ) {
        String sql = """
                SELECT ra.id AS assignment_id,
                       ra.room_id,
                       ra.reservation_room_id,
                       ra.assigned_from,
                       ra.assigned_until,
                       r.id AS reservation_id,
                       r.primary_guest_id AS guest_id,
                       g.name AS guest_name,
                       r.check_in_date,
                       r.check_out_date,
                       r.status AS reservation_status,
                       bs.name AS booking_source_name
                FROM room_assignments ra
                JOIN rooms rm ON rm.id = ra.room_id
                JOIN reservation_rooms rr ON rr.id = ra.reservation_room_id
                JOIN reservations r ON r.id = rr.reservation_id
                JOIN guests g ON g.id = r.primary_guest_id
                JOIN booking_sources bs ON bs.id = r.booking_source_id
                WHERE rm.property_id = ?
                  AND r.property_id = ?
                  AND ra.status = 'ASSIGNED'
                  AND ra.assigned_from < ?
                  AND ra.assigned_until > ?
                ORDER BY ra.assigned_from ASC, ra.assigned_until ASC, ra.id ASC
                """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new AssignedBlockRow(
                        rs.getObject("assignment_id", UUID.class),
                        rs.getObject("room_id", UUID.class),
                        rs.getObject("reservation_room_id", UUID.class),
                        toLocalDate(rs.getDate("assigned_from")),
                        toLocalDate(rs.getDate("assigned_until")),
                        rs.getObject("reservation_id", UUID.class),
                        rs.getObject("guest_id", UUID.class),
                        rs.getString("guest_name"),
                        toLocalDate(rs.getDate("check_in_date")),
                        toLocalDate(rs.getDate("check_out_date")),
                        ReservationStatus.valueOf(rs.getString("reservation_status")),
                        rs.getString("booking_source_name")
                ),
                propertyId,
                propertyId,
                Date.valueOf(endDateExclusive),
                Date.valueOf(startDate)
        );
    }

    private List<ActiveReservationRoomRow> fetchActiveReservationRooms(
            UUID propertyId,
            LocalDate startDate,
            LocalDate endDateExclusive
    ) {
        String sql = """
                SELECT rr.id AS reservation_room_id,
                       rr.reservation_id,
                       rr.room_type_id,
                       rt.name AS room_type_name,
                       (rr.quantity - rr.cancelled_quantity) AS active_quantity,
                       r.primary_guest_id AS guest_id,
                       g.name AS guest_name,
                       r.check_in_date,
                       r.check_out_date,
                       r.status AS reservation_status,
                       bs.name AS booking_source_name
                FROM reservation_rooms rr
                JOIN reservations r ON r.id = rr.reservation_id
                JOIN room_types rt ON rt.id = rr.room_type_id
                JOIN guests g ON g.id = r.primary_guest_id
                JOIN booking_sources bs ON bs.id = r.booking_source_id
                WHERE r.property_id = ?
                  AND r.status IN ('PENDING', 'CONFIRMED', 'CHECKED_IN')
                  AND rr.status <> 'CANCELLED'
                  AND (rr.quantity - rr.cancelled_quantity) > 0
                  AND r.check_in_date < ?
                  AND r.check_out_date > ?
                ORDER BY r.check_in_date ASC, r.check_out_date ASC, rr.id ASC
                """;
        return jdbcTemplate.query(
                sql,
                (rs, rowNum) -> new ActiveReservationRoomRow(
                        rs.getObject("reservation_room_id", UUID.class),
                        rs.getObject("reservation_id", UUID.class),
                        rs.getObject("room_type_id", UUID.class),
                        rs.getString("room_type_name"),
                        rs.getInt("active_quantity"),
                        rs.getObject("guest_id", UUID.class),
                        rs.getString("guest_name"),
                        toLocalDate(rs.getDate("check_in_date")),
                        toLocalDate(rs.getDate("check_out_date")),
                        ReservationStatus.valueOf(rs.getString("reservation_status")),
                        rs.getString("booking_source_name")
                ),
                propertyId,
                Date.valueOf(endDateExclusive),
                Date.valueOf(startDate)
        );
    }

    private static List<UncoveredDateRange> computeUncoveredRanges(
            LocalDate checkInDate,
            LocalDate checkOutDate,
            LocalDate windowStart,
            LocalDate windowEndExclusive,
            int activeQuantity,
            List<AssignedBlockRow> assignments
    ) {
        LocalDate effectiveStart = checkInDate.isAfter(windowStart) ? checkInDate : windowStart;
        LocalDate effectiveEnd = checkOutDate.isBefore(windowEndExclusive) ? checkOutDate : windowEndExclusive;
        if (!effectiveStart.isBefore(effectiveEnd)) {
            return List.of();
        }

        List<UncoveredDateRange> ranges = new ArrayList<>();
        LocalDate currentRangeStart = null;
        int currentRangeQty = 0;

        for (LocalDate night = effectiveStart; night.isBefore(effectiveEnd); night = night.plusDays(1)) {
            Set<UUID> assignedRoomsOnNight = new HashSet<>();
            for (AssignedBlockRow assignment : assignments) {
                if (!night.isBefore(assignment.assignedFrom()) && night.isBefore(assignment.assignedUntil())) {
                    assignedRoomsOnNight.add(assignment.roomId());
                }
            }
            int uncovered = Math.max(0, activeQuantity - assignedRoomsOnNight.size());

            if (uncovered > 0) {
                if (currentRangeStart == null) {
                    currentRangeStart = night;
                    currentRangeQty = uncovered;
                } else if (currentRangeQty != uncovered) {
                    ranges.add(new UncoveredDateRange(currentRangeStart, night, currentRangeQty));
                    currentRangeStart = night;
                    currentRangeQty = uncovered;
                }
            } else if (currentRangeStart != null) {
                ranges.add(new UncoveredDateRange(currentRangeStart, night, currentRangeQty));
                currentRangeStart = null;
                currentRangeQty = 0;
            }
        }

        if (currentRangeStart != null) {
            ranges.add(new UncoveredDateRange(currentRangeStart, effectiveEnd, currentRangeQty));
        }

        return ranges;
    }

    private static LocalDate toLocalDate(Date sqlDate) {
        return sqlDate != null ? sqlDate.toLocalDate() : null;
    }

    private record RoomRow(
            UUID id,
            String roomNumber,
            String name,
            String floor,
            UUID roomTypeId,
            String roomTypeName,
            String roomTypeCode,
            RoomStatus status,
            HousekeepingStatus housekeepingStatus,
            boolean active
    ) {
    }

    private record AssignedBlockRow(
            UUID assignmentId,
            UUID roomId,
            UUID reservationRoomId,
            LocalDate assignedFrom,
            LocalDate assignedUntil,
            UUID reservationId,
            UUID guestId,
            String guestDisplayName,
            LocalDate checkInDate,
            LocalDate checkOutDate,
            ReservationStatus reservationStatus,
            String bookingSourceName
    ) {
    }

    private record ActiveReservationRoomRow(
            UUID reservationRoomId,
            UUID reservationId,
            UUID roomTypeId,
            String roomTypeName,
            int activeQuantity,
            UUID guestId,
            String guestDisplayName,
            LocalDate checkInDate,
            LocalDate checkOutDate,
            ReservationStatus reservationStatus,
            String bookingSourceName
    ) {
    }
}
