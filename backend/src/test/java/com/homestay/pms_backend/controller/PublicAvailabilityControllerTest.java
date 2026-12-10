package com.homestay.pms_backend.controller;

import org.junit.jupiter.api.Test;
import java.time.LocalDate;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class PublicAvailabilityControllerTest {
    private static LocalDate d(int day) {
        return LocalDate.of(2027, 1, day);
    }

    @Test
    void sequentialBookingsDoNotCountAsSimultaneousOccupancy() {
        assertThat(PublicAvailabilityController.maxOverlappingUnits(
                List.<Object[]>of(
                    new Object[]{d(1), d(3), 1L},
                    new Object[]{d(3), d(5), 1L}),
                d(1), d(5))).isEqualTo(1);
    }

    @Test
    void overlappingBookingsAndClippedStayBoundariesAreCounted() {
        assertThat(PublicAvailabilityController.maxOverlappingUnits(
                List.<Object[]>of(
                    new Object[]{d(1), d(5), 2L},
                    new Object[]{d(2), d(4), 3L},
                    new Object[]{d(6), d(8), 10L}),
                d(2), d(4))).isEqualTo(5);
    }

    @Test
    void checkOutIsExclusiveAndNonOverlappingStaysDoNotBlock() {
        assertThat(PublicAvailabilityController.maxOverlappingUnits(
                List.<Object[]>of(new Object[]{d(1), d(3), 4L}),
                d(3), d(5))).isZero();
    }
}
