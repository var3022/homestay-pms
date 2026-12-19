package com.homestay.pms_backend.service.channel;

import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.security.authorization.PropertyAuthorizationGuard;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
public class ChannelInventoryPreviewService {
    private final PropertyAuthorizationGuard authorization;
    private final JdbcTemplate jdbc;

    public ChannelInventoryPreviewService(PropertyAuthorizationGuard authorization, JdbcTemplate jdbc) {
        this.authorization = Objects.requireNonNull(authorization);
        this.jdbc = Objects.requireNonNull(jdbc);
    }

    /**
     * Snapshot-only. No credentials, OTA network calls, booking mutations, or outbox writes.
     * Repeatable-read prevents the two source queries from seeing different booking commits.
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ChannelInventoryCalculator.Preview preview(UUID propertyId, LocalDate startDate, LocalDate endDate) {
        if (propertyId == null || startDate == null || endDate == null) {
            throw new BusinessValidationException("Property and date range are required.");
        }
        if (endDate.isBefore(startDate) || ChronoUnit.DAYS.between(startDate, endDate) >= 90) {
            throw new BusinessValidationException("Select 1 to 90 calendar days for the inventory preview.");
        }
        authorization.requirePropertyExistenceAndAccess(propertyId, StaffOperation.ROOM_READ);

        // Capacity deliberately uses active, available physical inventory, not room-type base occupancy.
        List<ChannelInventoryCalculator.Capacity> capacities = jdbc.query(
                """
                SELECT rt.id, rt.code, rt.name, COUNT(r.id) AS active_rooms
                FROM room_types rt
                LEFT JOIN rooms r
                  ON r.room_type_id = rt.id
                 AND r.property_id = rt.property_id
                 AND r.is_active = TRUE
                 AND r.status <> 'OUT_OF_SERVICE'
                WHERE rt.property_id = ? AND rt.is_active = TRUE
                GROUP BY rt.id, rt.code, rt.name
                ORDER BY rt.code, rt.id
                """,
                (rs, index) -> new ChannelInventoryCalculator.Capacity(
                        rs.getObject("id", UUID.class),
                        rs.getString("code"),
                        rs.getString("name"),
                        Math.toIntExact(rs.getLong("active_rooms"))
                ),
                propertyId
        );

        // PMS active demand includes PENDING to protect inventory even before confirmation.
        // A checkout does not consume its departure night. Cancellations do not consume stock.
        List<ChannelInventoryCalculator.Demand> demands = jdbc.query(
                """
                SELECT rr.room_type_id, b.check_in_date, b.check_out_date,
                       (rr.quantity - rr.cancelled_quantity) AS active_quantity
                FROM reservation_rooms rr
                JOIN reservations b ON b.id = rr.reservation_id
                WHERE b.property_id = ?
                  AND b.status IN ('PENDING', 'CONFIRMED', 'CHECKED_IN')
                  AND rr.status <> 'CANCELLED'
                  AND (rr.quantity - rr.cancelled_quantity) > 0
                  AND b.check_in_date <= ?
                  AND b.check_out_date > ?
                ORDER BY rr.room_type_id, b.check_in_date, b.id, rr.id
                """,
                (rs, index) -> new ChannelInventoryCalculator.Demand(
                        rs.getObject("room_type_id", UUID.class),
                        rs.getDate("check_in_date").toLocalDate(),
                        rs.getDate("check_out_date").toLocalDate(),
                        rs.getInt("active_quantity")
                ),
                propertyId, Date.valueOf(endDate), Date.valueOf(startDate)
        );
        try {
            return ChannelInventoryCalculator.calculate(propertyId, startDate, endDate, capacities, demands);
        } catch (IllegalArgumentException | ArithmeticException ex) {
            // No partial/incorrect inventory must ever be distributed to an OTA.
            throw new BusinessValidationException(
                    "Inventory needs reconciliation before OTA syncing can be enabled."
            );
        }
    }
}
