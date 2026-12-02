package com.homestay.pms_backend.dto;

import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public record ReservationCalendarResponse(
        UUID propertyId,
        LocalDate startDate,
        LocalDate endDate,
        LocalDate propertyToday,
        String timezone,
        List<CalendarRoom> rooms,
        List<UnassignedBooking> unassignedBookings
) {
    public record CalendarRoom(
            UUID id,
            String roomNumber,
            String name,
            String floor,
            UUID roomTypeId,
            String roomTypeName,
            String roomTypeCode,
            RoomStatus status,
            HousekeepingStatus housekeepingStatus,
            boolean active,
            List<CalendarAssignedBlock> assignedBlocks
    ) {
    }

    public record CalendarAssignedBlock(
            UUID assignmentId,
            UUID reservationId,
            UUID reservationRoomId,
            UUID guestId,
            String guestDisplayName,
            LocalDate assignedFrom,
            LocalDate assignedUntil,
            LocalDate checkInDate,
            LocalDate checkOutDate,
            ReservationStatus reservationStatus,
            String bookingSourceName,
            boolean occupyingInventory
    ) {
    }

    public record UnassignedBooking(
            UUID reservationId,
            UUID reservationRoomId,
            UUID guestId,
            String guestDisplayName,
            UUID roomTypeId,
            String roomTypeName,
            LocalDate checkInDate,
            LocalDate checkOutDate,
            int activeQuantity,
            ReservationStatus reservationStatus,
            String bookingSourceName,
            List<UncoveredDateRange> uncoveredRanges
    ) {
    }

    public record UncoveredDateRange(
            LocalDate startDate,
            LocalDate endDateExclusive,
            int unassignedQuantity
    ) {
    }
}
