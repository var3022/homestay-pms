package com.homestay.pms_backend.service.channel;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ChannelInventoryCalculatorTest {
    private final UUID property = UUID.randomUUID();
    private final UUID deluxe = UUID.randomUUID();
    private final UUID standard = UUID.randomUUID();
    private final LocalDate dec20 = LocalDate.of(2026, 12, 20);

    private ChannelInventoryCalculator.Preview compute(
            List<ChannelInventoryCalculator.Capacity> capacity,
            List<ChannelInventoryCalculator.Demand> demand,
            LocalDate from, LocalDate to
    ) {
        return ChannelInventoryCalculator.calculate(property, from, to, capacity, demand);
    }

    @Test
    void tracksRoomTypeNightlyCapacityWithoutConsumingCheckoutNight() {
        var p = compute(
                List.of(
                        new ChannelInventoryCalculator.Capacity(deluxe, "DELUXE", "Deluxe", 2),
                        new ChannelInventoryCalculator.Capacity(standard, "STD", "Standard", 1)
                ),
                List.of(
                        new ChannelInventoryCalculator.Demand(deluxe, dec20, dec20.plusDays(2), 1),
                        new ChannelInventoryCalculator.Demand(deluxe, dec20.plusDays(1), dec20.plusDays(3), 1),
                        new ChannelInventoryCalculator.Demand(standard, dec20, dec20.plusDays(1), 1)
                ),
                dec20, dec20.plusDays(3)
        );
        assertThat(p.externalPublishingEnabled()).isFalse();
        assertThat(p.hasOversoldNights()).isFalse();
        assertThat(p.roomTypes()).hasSize(2);
        assertThat(p.roomTypes().get(0).nights())
                .extracting(ChannelInventoryCalculator.Night::available)
                .containsExactly(1, 0, 1, 2);
        assertThat(p.roomTypes().get(1).nights())
                .extracting(ChannelInventoryCalculator.Night::available)
                .containsExactly(0, 1, 1, 1);
    }

    @Test
    void backToBackReservationsUseTheSameRoomOnCheckoutDate() {
        var p = compute(
                List.of(new ChannelInventoryCalculator.Capacity(deluxe, "D", "Deluxe", 1)),
                List.of(
                        new ChannelInventoryCalculator.Demand(deluxe, dec20, dec20.plusDays(1), 1),
                        new ChannelInventoryCalculator.Demand(deluxe, dec20.plusDays(1), dec20.plusDays(2), 1)
                ),
                dec20, dec20.plusDays(2)
        );
        assertThat(p.roomTypes().get(0).nights())
                .extracting(ChannelInventoryCalculator.Night::reserved)
                .containsExactly(1, 1, 0);
        assertThat(p.hasOversoldNights()).isFalse();
    }

    @Test
    void neverPublishesNegativeAvailabilityWhenOverbookedOrOutOfService() {
        var p = compute(
                List.of(new ChannelInventoryCalculator.Capacity(deluxe, "D", "Deluxe", 0)),
                List.of(new ChannelInventoryCalculator.Demand(deluxe, dec20, dec20.plusDays(1), 1)),
                dec20, dec20
        );
        assertThat(p.hasOversoldNights()).isTrue();
        var night = p.roomTypes().get(0).nights().get(0);
        assertThat(night.reserved()).isEqualTo(1);
        assertThat(night.available()).isZero();
        assertThat(night.oversold()).isTrue();
        assertThat(p.externalPublishingEnabled()).isFalse();
    }

    @Test
    void reservationsForInactiveRoomTypeBlockReconciliation() {
        assertThatThrownBy(() -> compute(
                List.of(new ChannelInventoryCalculator.Capacity(deluxe, "D", "Deluxe", 1)),
                List.of(new ChannelInventoryCalculator.Demand(standard, dec20, dec20.plusDays(1), 1)),
                dec20, dec20
        )).isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("unavailable room type");
    }

    @Test
    void rejectsLongOrReversedRangesAndDuplicateRoomTypes() {
        var one = List.of(new ChannelInventoryCalculator.Capacity(deluxe, "D", "Deluxe", 1));
        assertThatThrownBy(() -> compute(one, List.of(), dec20.plusDays(1), dec20))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> compute(one, List.of(), dec20, dec20.plusDays(90)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> compute(List.of(one.get(0), one.get(0)), List.of(), dec20, dec20))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
