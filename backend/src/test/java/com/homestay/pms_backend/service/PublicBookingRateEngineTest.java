package com.homestay.pms_backend.service;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.LocalDate;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicBookingRateEngineTest {
    private static LocalDate d(int day) { return LocalDate.of(2027, 1, day); }
    private static PublicBookingRateEngine.ApprovedTariff tariff() {
        return new PublicBookingRateEngine.ApprovedTariff(
                "LV", "STANDARD", "ROOM_ONLY", d(1), d(31),
                new BigDecimal("1290.00"), new BigDecimal("250.00"),
                2, 3, new BigDecimal("0"));
    }

    @Test
    void calculatesTwoNightBaseTotalFromTrustedTariff() {
        var result = PublicBookingRateEngine.price(tariff(), "LV", "STANDARD",
                "ROOM_ONLY", d(3), d(5), 2, 1);
        assertThat(result.nights()).isEqualTo(2);
        assertThat(result.total()).isEqualByComparingTo("2580.00");
        assertThat(result.tax()).isZero();
    }

    @Test
    void extraGuestAndExplicitTaxAreAppliedAndRounded() {
        var a = tariff();
        var taxed = new PublicBookingRateEngine.ApprovedTariff(
                a.propertyCode(), a.roomTypeCode(), a.packageCode(),
                a.effectiveFrom(), a.effectiveUntilExclusive(),
                a.nightlyBaseRate(), a.extraGuestNightlyRate(),
                a.baseGuests(), a.maxGuests(), new BigDecimal("5"));
        var result = PublicBookingRateEngine.price(taxed, "LV", "STANDARD",
                "ROOM_ONLY", d(3), d(4), 3, 1);
        assertThat(result.accommodation()).isEqualByComparingTo("1290");
        assertThat(result.extras()).isEqualByComparingTo("250");
        assertThat(result.tax()).isEqualByComparingTo("77");
        assertThat(result.total()).isEqualByComparingTo("1617");
    }

    @Test
    void rejectsWrongPropertyRoomOrPackageAndDateWithoutCoverage() {
        assertThatThrownBy(() -> PublicBookingRateEngine.price(
                tariff(), "OTHER", "STANDARD", "ROOM_ONLY", d(3), d(5), 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PublicBookingRateEngine.price(
                tariff(), "LV", "DELUXE", "ROOM_ONLY", d(3), d(5), 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PublicBookingRateEngine.price(
                tariff(), "LV", "STANDARD", "BREAKFAST", d(3), d(5), 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> PublicBookingRateEngine.price(
                tariff(), "LV", "STANDARD", "ROOM_ONLY", d(29), d(31).plusDays(1), 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsGuestsExceedingCapacityAndMissingTaxPolicy() {
        assertThatThrownBy(() -> PublicBookingRateEngine.price(
                tariff(), "LV", "STANDARD", "ROOM_ONLY", d(3), d(5), 4, 1))
                .isInstanceOf(IllegalArgumentException.class);
        var t = tariff();
        var missingTax = new PublicBookingRateEngine.ApprovedTariff(
                t.propertyCode(), t.roomTypeCode(), t.packageCode(), t.effectiveFrom(),
                t.effectiveUntilExclusive(), t.nightlyBaseRate(), t.extraGuestNightlyRate(),
                t.baseGuests(), t.maxGuests(), null);
        assertThatThrownBy(() -> PublicBookingRateEngine.price(
                missingTax, "LV", "STANDARD", "ROOM_ONLY", d(3), d(5), 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void ratesNeverComeFromClientSubmittedTotal() {
        // No client amount is accepted by the public rate engine's interface.
        var result = PublicBookingRateEngine.price(tariff(), "LV", "STANDARD",
                "ROOM_ONLY", d(3), d(4), 2, 1);
        assertThat(result.total()).isEqualByComparingTo("1290.00");
    }
}
