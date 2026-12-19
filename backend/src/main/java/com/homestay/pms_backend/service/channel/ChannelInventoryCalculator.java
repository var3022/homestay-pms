package com.homestay.pms_backend.service.channel;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Pure, side-effect-free inventory calculation for an OTA DRY RUN.
 * An arrival consumes the check-in night and releases the checkout night.
 * Inventory is calculated from PMS reservations, never room assignments or OTA data.
 */
public final class ChannelInventoryCalculator {
    private ChannelInventoryCalculator() {}

    public record Capacity(UUID roomTypeId, String roomTypeCode, String roomTypeName, int activeRooms) {
        public Capacity {
            Objects.requireNonNull(roomTypeId);
            if (activeRooms < 0) throw new IllegalArgumentException("Negative room capacity.");
        }
    }

    public record Demand(UUID roomTypeId, LocalDate checkIn, LocalDate checkOut, int rooms) {
        public Demand {
            Objects.requireNonNull(roomTypeId);
            Objects.requireNonNull(checkIn);
            Objects.requireNonNull(checkOut);
            if (!checkIn.isBefore(checkOut) || rooms <= 0) {
                throw new IllegalArgumentException("Demand must have a nonempty stay and positive room quantity.");
            }
        }
    }

    public record Night(LocalDate date, int capacity, int reserved, int available, boolean oversold) {}

    public record RoomTypeInventory(
            UUID roomTypeId, String roomTypeCode, String roomTypeName,
            int activeRooms, List<Night> nights
    ) {}

    public record Preview(
            UUID propertyId, LocalDate startDate, LocalDate endDate,
            boolean externalPublishingEnabled, boolean hasOversoldNights,
            List<RoomTypeInventory> roomTypes
    ) {}

    /** endDate is inclusive for display, while each booking's checkout is exclusive. */
    public static Preview calculate(
            UUID propertyId, LocalDate startDate, LocalDate endDate,
            List<Capacity> capacities, List<Demand> demands
    ) {
        Objects.requireNonNull(propertyId);
        Objects.requireNonNull(startDate);
        Objects.requireNonNull(endDate);
        Objects.requireNonNull(capacities);
        Objects.requireNonNull(demands);
        if (endDate.isBefore(startDate) || ChronoUnit.DAYS.between(startDate, endDate) >= 90) {
            throw new IllegalArgumentException("Preview must cover 1 to 90 calendar days.");
        }
        int count = Math.toIntExact(ChronoUnit.DAYS.between(startDate, endDate) + 1);
        LocalDate endExclusive = endDate.plusDays(1);
        Map<UUID, int[]> reserved = new HashMap<>();
        for (Capacity capacity : capacities) {
            if (reserved.putIfAbsent(capacity.roomTypeId(), new int[count]) != null) {
                throw new IllegalArgumentException("Duplicate room type in capacity snapshot.");
            }
        }
        for (Demand demand : demands) {
            int[] byNight = reserved.get(demand.roomTypeId());
            if (byNight == null) {
                // A stale/deactivated room-type booking is not publishable; require reconciliation.
                throw new IllegalArgumentException("Reservation refers to an unavailable room type.");
            }
            LocalDate from = demand.checkIn().isAfter(startDate) ? demand.checkIn() : startDate;
            LocalDate to = demand.checkOut().isBefore(endExclusive) ? demand.checkOut() : endExclusive;
            for (LocalDate night = from; night.isBefore(to); night = night.plusDays(1)) {
                int offset = Math.toIntExact(ChronoUnit.DAYS.between(startDate, night));
                byNight[offset] = Math.addExact(byNight[offset], demand.rooms());
            }
        }
        boolean oversold = false;
        List<RoomTypeInventory> types = new ArrayList<>();
        for (Capacity capacity : capacities) {
            int[] byNight = reserved.get(capacity.roomTypeId());
            List<Night> nights = new ArrayList<>(count);
            for (int offset = 0; offset < count; offset++) {
                int reservedRooms = byNight[offset];
                boolean nightOversold = reservedRooms > capacity.activeRooms();
                oversold |= nightOversold;
                nights.add(new Night(
                        startDate.plusDays(offset), capacity.activeRooms(), reservedRooms,
                        Math.max(0, capacity.activeRooms() - reservedRooms), nightOversold
                ));
            }
            types.add(new RoomTypeInventory(
                    capacity.roomTypeId(), capacity.roomTypeCode(), capacity.roomTypeName(),
                    capacity.activeRooms(), List.copyOf(nights)
            ));
        }
        // Hard gate: no OTA publishing capability is provided by this calculator.
        return new Preview(propertyId, startDate, endDate, false, oversold, List.copyOf(types));
    }
}
