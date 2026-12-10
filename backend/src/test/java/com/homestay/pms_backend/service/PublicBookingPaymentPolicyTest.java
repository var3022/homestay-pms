package com.homestay.pms_backend.service;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicBookingPaymentPolicyTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 10);

    @Test
    void exactlyThreeCalendarDaysAllowsAdvanceOrFullPayment() {
        var terms = PublicBookingPaymentPolicy.forCheckIn(TODAY, TODAY.plusDays(3), 40);
        assertThat(terms.choice()).isEqualTo(PublicBookingPaymentPolicy.PaymentChoice.ADVANCE_OR_FULL);
        assertThat(terms.advancePercent()).isEqualTo(40);
        assertThat(terms.remainingPercent()).isEqualTo(60);
        assertThat(terms.daysUntilCheckIn()).isEqualTo(3);
        assertThat(terms.paymentRequiredForConfirmation()).isTrue();
    }

    @Test
    void twoDaysOrSameDayRequiresFullPayment() {
        for (int days = 0; days < 3; days++) {
            var terms = PublicBookingPaymentPolicy.forCheckIn(TODAY, TODAY.plusDays(days), 40);
            assertThat(terms.choice()).isEqualTo(PublicBookingPaymentPolicy.PaymentChoice.FULL_ONLY);
            assertThat(terms.advancePercent()).isEqualTo(100);
            assertThat(terms.remainingPercent()).isZero();
            assertThat(terms.paymentRequiredForConfirmation()).isTrue();
        }
    }

    @Test
    void noApprovedAdvancePercentageNeverEnablesPartialPayment() {
        for (int invalid : new int[]{-1, 0, 100, 101}) {
            var terms = PublicBookingPaymentPolicy.forCheckIn(TODAY, TODAY.plusDays(5), invalid);
            assertThat(terms.choice()).isEqualTo(PublicBookingPaymentPolicy.PaymentChoice.FULL_ONLY);
        }
    }

    @Test
    void rejectsPastCheckIn() {
        assertThatThrownBy(() -> PublicBookingPaymentPolicy.forCheckIn(
                TODAY, TODAY.minusDays(1), 40)).isInstanceOf(IllegalArgumentException.class);
    }
}
