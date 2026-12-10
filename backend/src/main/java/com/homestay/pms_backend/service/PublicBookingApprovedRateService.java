package com.homestay.pms_backend.service;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Reads only operator-approved nightly tariffs from the PMS database.
 * Never accepts prices, tax amounts, or approval claims from a browser.
 * Missing nights and mismatched occupancy rules fail closed.
 *
 * Not a public quote endpoint, room hold, or payment operation.
 */
@Service
public class PublicBookingApprovedRateService {

    public record NightRate(LocalDate stayNight, String packageCode,
                            BigDecimal baseRate, BigDecimal extraGuestRate,
                            int baseGuests, int maxGuests, BigDecimal taxPercent) {}

    private final JdbcTemplate jdbc;

    public PublicBookingApprovedRateService(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public PublicBookingRateEngine.StayPrice priceApprovedStay(
            UUID propertyId, UUID roomTypeId, String packageCode,
            LocalDate checkIn, LocalDate checkOut, int guests, int quantity) {
        if (propertyId == null || roomTypeId == null || packageCode == null
                || !packageCode.matches("[A-Za-z0-9_-]{1,60}")
                || checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)
                || ChronoUnit.DAYS.between(checkIn, checkOut) > 60
                || quantity < 1 || quantity > 10 || guests < 1 || guests > 30) {
            throw new IllegalArgumentException("Invalid approved-rate request.");
        }
        List<NightRate> rates = jdbc.query("""
                SELECT stay_night, package_code, nightly_base_rate,
                       extra_guest_nightly_rate, base_guests, max_guests, tax_percent
                FROM public_booking_nightly_tariffs
                WHERE property_id = ? AND room_type_id = ? AND package_code = ?
                  AND stay_night >= ? AND stay_night < ? AND status = 'APPROVED'
                ORDER BY stay_night
                """, (rs, index) -> new NightRate(
                    rs.getDate("stay_night").toLocalDate(),
                    rs.getString("package_code"),
                    rs.getBigDecimal("nightly_base_rate"),
                    rs.getBigDecimal("extra_guest_nightly_rate"),
                    rs.getInt("base_guests"),
                    rs.getInt("max_guests"),
                    rs.getBigDecimal("tax_percent")),
                propertyId, roomTypeId, packageCode, checkIn, checkOut);
        int expectedNights = Math.toIntExact(ChronoUnit.DAYS.between(checkIn, checkOut));
        if (rates.size() != expectedNights) {
            throw new IllegalStateException("Approved room rates are missing for some stay dates.");
        }

        BigDecimal accommodation = BigDecimal.ZERO;
        BigDecimal extras = BigDecimal.ZERO;
        BigDecimal taxable = BigDecimal.ZERO;
        BigDecimal tax = BigDecimal.ZERO;
        for (int day = 0; day < expectedNights; day++) {
            NightRate night = rates.get(day);
            LocalDate date = checkIn.plusDays(day);
            if (!date.equals(night.stayNight())) {
                throw new IllegalStateException("Approved tariff has a missing or duplicated night.");
            }
            var trusted = new PublicBookingRateEngine.ApprovedTariff(
                    propertyId.toString(), roomTypeId.toString(), night.packageCode(),
                    date, date.plusDays(1), night.baseRate(), night.extraGuestRate(),
                    night.baseGuests(), night.maxGuests(), night.taxPercent());
            var priced = PublicBookingRateEngine.price(
                    trusted, propertyId.toString(), roomTypeId.toString(), packageCode,
                    date, date.plusDays(1), guests, quantity);
            accommodation = accommodation.add(priced.accommodation());
            extras = extras.add(priced.extras());
            taxable = taxable.add(priced.taxableSubtotal());
            tax = tax.add(priced.tax());
        }
        BigDecimal total = taxable.add(tax);
        if (total.compareTo(new BigDecimal("100000000.00")) > 0) {
            throw new IllegalArgumentException("Approved stay total exceeds limit.");
        }
        return new PublicBookingRateEngine.StayPrice(
                expectedNights, guests, quantity, accommodation,
                extras, taxable, tax, total);
    }
}
