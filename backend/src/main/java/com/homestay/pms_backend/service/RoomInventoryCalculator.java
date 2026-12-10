package com.homestay.pms_backend.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Exact peak nightly occupancy for half-open check-in / check-out date intervals. */
public final class RoomInventoryCalculator {
    private RoomInventoryCalculator() {}

    public static long maxOverlappingUnits(
            List<Object[]> intervals, LocalDate checkIn, LocalDate checkOut) {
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
        long active = 0, peak = 0;
        for (Map.Entry<LocalDate, Long> event : events.entrySet()) {
            if (!event.getKey().isBefore(checkOut)) break;
            active += event.getValue();
            peak = Math.max(peak, active);
        }
        return peak;
    }
}
