package com.homestay.pms_backend.service;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Public direct-booking payment eligibility only. This is NOT a price quote,
 * reservation hold, authorization or confirmation.
 *
 * Check-in at least three calendar days after booking date qualifies for
 * configurable advance payment; closer check-ins require full payment.
 * A disabled/invalid advance percentage fails safely to full payment only.
 */
public final class PublicBookingPaymentPolicy {
    private PublicBookingPaymentPolicy() {}

    public enum PaymentChoice { FULL_ONLY, ADVANCE_OR_FULL }

    public record Terms(PaymentChoice choice, int advancePercent,
                        int remainingPercent, int daysUntilCheckIn,
                        boolean paymentRequiredForConfirmation) {}

    public static Terms forCheckIn(LocalDate bookedOn, LocalDate checkIn, int configuredAdvancePercent) {
        if (bookedOn == null || checkIn == null || checkIn.isBefore(bookedOn)) {
            throw new IllegalArgumentException("Check-in must not precede the booking date.");
        }
        int days = Math.toIntExact(ChronoUnit.DAYS.between(bookedOn, checkIn));
        boolean advanceEnabled = days >= 3 &&
                configuredAdvancePercent >= 1 && configuredAdvancePercent <= 99;
        if (!advanceEnabled) {
            return new Terms(PaymentChoice.FULL_ONLY, 100, 0, days, true);
        }
        return new Terms(PaymentChoice.ADVANCE_OR_FULL, configuredAdvancePercent,
                100 - configuredAdvancePercent, days, true);
    }
}
