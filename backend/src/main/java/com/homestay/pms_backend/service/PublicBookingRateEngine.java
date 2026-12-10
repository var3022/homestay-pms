package com.homestay.pms_backend.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/**
 * Fail-closed quote math. Rates and tax must be supplied by a trusted,
 * property-scoped server tariff record approved by the operator.
 * Never take these values from a public request or frontend pricingData.ts.
 * This does not verify tariff approval, inventory or reserve any room.
 */
public final class PublicBookingRateEngine {
    private PublicBookingRateEngine() {}

    public record ApprovedTariff(
            String propertyCode, String roomTypeCode, String packageCode,
            LocalDate effectiveFrom, LocalDate effectiveUntilExclusive,
            BigDecimal nightlyBaseRate, BigDecimal extraGuestNightlyRate,
            int baseGuests, int maxGuests, BigDecimal taxPercent) {}

    public record StayPrice(int nights, int guests, int quantity,
                            BigDecimal accommodation, BigDecimal extras,
                            BigDecimal taxableSubtotal, BigDecimal tax,
                            BigDecimal total) {}

    private static BigDecimal currency(BigDecimal x) {
        return x.setScale(2, RoundingMode.HALF_UP);
    }

    public static StayPrice price(ApprovedTariff tariff, String expectedProperty,
                                  String roomTypeCode, String packageCode,
                                  LocalDate checkIn, LocalDate checkOut, int guests, int quantity) {
        Objects.requireNonNull(tariff, "An approved server tariff is required");
        if (expectedProperty == null || !expectedProperty.equals(tariff.propertyCode())
                || roomTypeCode == null || !roomTypeCode.equals(tariff.roomTypeCode())
                || packageCode == null || !packageCode.equals(tariff.packageCode())) {
            throw new IllegalArgumentException("Tariff does not apply to the requested property, room or package.");
        }
        if (checkIn == null || checkOut == null || !checkOut.isAfter(checkIn)
                || tariff.effectiveFrom() == null || tariff.effectiveUntilExclusive() == null
                || checkIn.isBefore(tariff.effectiveFrom())
                || checkOut.isAfter(tariff.effectiveUntilExclusive())) {
            throw new IllegalArgumentException("No approved tariff covers every night of this stay.");
        }
        long stayNights = ChronoUnit.DAYS.between(checkIn, checkOut);
        if (stayNights > 60 || quantity < 1 || quantity > 10
                || tariff.baseGuests() < 1 || tariff.maxGuests() < tariff.baseGuests()
                || guests < 1 || guests > tariff.maxGuests() * quantity
                || tariff.nightlyBaseRate() == null || tariff.extraGuestNightlyRate() == null
                || tariff.taxPercent() == null) {
            throw new IllegalArgumentException("Invalid stay, guest count or tariff configuration.");
        }
        if (tariff.nightlyBaseRate().signum() <= 0 || tariff.extraGuestNightlyRate().signum() < 0
                || tariff.nightlyBaseRate().scale() > 2 || tariff.extraGuestNightlyRate().scale() > 2
                || tariff.taxPercent().signum() < 0 || tariff.taxPercent().compareTo(new BigDecimal("100")) > 0
                || tariff.taxPercent().scale() > 3) {
            throw new IllegalArgumentException("Invalid approved rate or tax configuration.");
        }
        BigDecimal nights = BigDecimal.valueOf(stayNights);
        BigDecimal accommodation = currency(tariff.nightlyBaseRate()
                .multiply(BigDecimal.valueOf(quantity)).multiply(nights));
        int extraGuests = Math.max(0, guests - tariff.baseGuests() * quantity);
        BigDecimal extras = currency(tariff.extraGuestNightlyRate()
                .multiply(BigDecimal.valueOf(extraGuests)).multiply(nights));
        BigDecimal subtotal = accommodation.add(extras);
        BigDecimal tax = currency(subtotal.multiply(tariff.taxPercent())
                .divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP));
        BigDecimal total = subtotal.add(tax);
        if (total.compareTo(new BigDecimal("100000000.00")) > 0) {
            throw new IllegalArgumentException("Total exceeds allowed limit.");
        }
        return new StayPrice(Math.toIntExact(stayNights), guests, quantity,
                accommodation, extras, subtotal, tax, total);
    }
}
