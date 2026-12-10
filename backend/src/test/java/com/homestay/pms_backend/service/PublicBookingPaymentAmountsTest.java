package com.homestay.pms_backend.service;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicBookingPaymentAmountsTest {
    private static final LocalDate BOOKED_ON = LocalDate.of(2026, 12, 10);
    private static PublicBookingPaymentPolicy.Terms terms(int days) {
        return PublicBookingPaymentPolicy.forCheckIn(BOOKED_ON, BOOKED_ON.plusDays(days), 30);
    }

    @Test
    void eligibleGuestCanChooseThirtyPercentAdvanceAndSettleSeventyAfterCheckIn() {
        var result = PublicBookingPaymentAmounts.calculate(
                new BigDecimal("1290.00"), terms(3), PublicBookingPaymentAmounts.Selection.ADVANCE);
        assertThat(result.payableNow()).isEqualByComparingTo("387.00");
        assertThat(result.payableAfterCheckIn()).isEqualByComparingTo("903.00");
        assertThat(result.payableNow().add(result.payableAfterCheckIn())).isEqualByComparingTo("1290.00");
    }

    @Test
    void eligibleGuestMayInsteadPayFullAmountImmediately() {
        var result = PublicBookingPaymentAmounts.calculate(
                new BigDecimal("1290.00"), terms(3), PublicBookingPaymentAmounts.Selection.FULL);
        assertThat(result.payableNow()).isEqualByComparingTo("1290.00");
        assertThat(result.payableAfterCheckIn()).isZero();
    }

    @Test
    void closeCheckInForbidsAdvanceButAllowsFullPayment() {
        for (int days = 0; days <= 2; days++) {
            var eligible = terms(days);
            assertThatThrownBy(() -> PublicBookingPaymentAmounts.calculate(
                    new BigDecimal("1500.00"), eligible, PublicBookingPaymentAmounts.Selection.ADVANCE))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThat(PublicBookingPaymentAmounts.calculate(
                    new BigDecimal("1500.00"), eligible, PublicBookingPaymentAmounts.Selection.FULL)
                    .payableNow()).isEqualByComparingTo("1500.00");
        }
    }

    @Test
    void fractionalRupeesRoundDepositAndPreserveTheExactBalance() {
        var result = PublicBookingPaymentAmounts.calculate(
                new BigDecimal("1000.01"), terms(10), PublicBookingPaymentAmounts.Selection.ADVANCE);
        assertThat(result.payableNow()).isEqualByComparingTo("300.00");
        assertThat(result.payableAfterCheckIn()).isEqualByComparingTo("700.01");
        assertThat(result.payableNow().add(result.payableAfterCheckIn())).isEqualByComparingTo("1000.01");
    }

    @Test
    void invalidServerAmountsAreRejected() {
        for (BigDecimal total : new BigDecimal[]{
                BigDecimal.ZERO, new BigDecimal("-10"), new BigDecimal("12.001")}) {
            assertThatThrownBy(() -> PublicBookingPaymentAmounts.calculate(
                    total, terms(5), PublicBookingPaymentAmounts.Selection.ADVANCE))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void extremelySmallQuoteNeverProducesZeroRupeeDeposit() {
        assertThatThrownBy(() -> PublicBookingPaymentAmounts.calculate(
                new BigDecimal("0.01"), terms(5), PublicBookingPaymentAmounts.Selection.ADVANCE))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
