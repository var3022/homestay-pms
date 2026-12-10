package com.homestay.pms_backend.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * Calculates customer payment choices from an already trusted, server-issued
 * quote total. Does NOT create a price, payment, hold, or confirmed booking.
 */
public final class PublicBookingPaymentAmounts {
    private PublicBookingPaymentAmounts() {}

    public enum Selection { ADVANCE, FULL }

    public record Amounts(BigDecimal total, BigDecimal payableNow,
                          BigDecimal payableAfterCheckIn, Selection selection) {}

    public static Amounts calculate(
            BigDecimal serverQuotedTotal,
            PublicBookingPaymentPolicy.Terms terms,
            Selection selection) {
        Objects.requireNonNull(terms, "Server booking policy terms are required");
        Objects.requireNonNull(selection, "Payment selection is required");
        if (serverQuotedTotal == null || serverQuotedTotal.signum() <= 0
                || serverQuotedTotal.scale() > 2) {
            throw new IllegalArgumentException("A positive server-issued INR total with at most two decimals is required.");
        }
        if (!terms.paymentRequiredForConfirmation()) {
            throw new IllegalArgumentException("This booking requires a verified payment policy.");
        }
        BigDecimal total = serverQuotedTotal.setScale(2, RoundingMode.UNNECESSARY);
        if (selection == Selection.FULL) {
            return new Amounts(total, total, BigDecimal.ZERO.setScale(2), selection);
        }
        if (terms.choice() != PublicBookingPaymentPolicy.PaymentChoice.ADVANCE_OR_FULL
                || terms.advancePercent() < 1 || terms.advancePercent() > 99
                || terms.remainingPercent() != 100 - terms.advancePercent()) {
            throw new IllegalArgumentException("Advance payment is not eligible for this check-in.");
        }
        BigDecimal advance = total.multiply(BigDecimal.valueOf(terms.advancePercent()))
                .divide(BigDecimal.valueOf(100), 2, RoundingMode.HALF_UP);
        if (advance.signum() <= 0 || advance.compareTo(total) >= 0) {
            throw new IllegalArgumentException("Advance amount cannot be zero or exceed the quote.");
        }
        return new Amounts(total, advance, total.subtract(advance), selection);
    }
}
