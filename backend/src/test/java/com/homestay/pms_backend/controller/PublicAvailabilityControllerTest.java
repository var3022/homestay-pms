package com.homestay.pms_backend.controller;

import org.junit.jupiter.api.Test;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import java.time.ZoneId;
import java.util.UUID;
import static org.mockito.Mockito.*;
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
    @Test
    void publicResultUsesConfiguredPropertyAndOnlyExposesAggregates() {
        PropertyRepository properties = mock(PropertyRepository.class);
        RoomTypeRepository types = mock(RoomTypeRepository.class);
        RoomRepository rooms = mock(RoomRepository.class);
        ReservationRoomRepository reservations = mock(ReservationRoomRepository.class);
        UUID propertyId = UUID.randomUUID();
        UUID typeId = UUID.randomUUID();
        Property property = new Property();
        property.setId(propertyId);
        property.setCode("LV_TEST");
        property.setActive(true);
        RoomType type = new RoomType();
        type.setId(typeId);
        type.setCode("STANDARD");
        type.setName("Standard Room");
        type.setPropertyId(propertyId);
        type.setActive(true);
        type.setBaseOccupancy(2);
        type.setMaxOccupancy(2);
        when(properties.findByCode("LV_TEST")).thenReturn(java.util.Optional.of(property));
        when(types.findByPropertyId(propertyId)).thenReturn(List.of(type));
        when(rooms.countByPropertyIdAndRoomTypeIdAndActiveTrueAndStatusNot(
                propertyId, typeId, RoomStatus.OUT_OF_SERVICE)).thenReturn(3L);
        LocalDate start = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(3);
        LocalDate end = start.plusDays(2);
        when(reservations.findActiveDemandIntervals(eq(propertyId), eq(typeId), anyList()))
                .thenReturn(List.<Object[]>of(new Object[]{start, end, 1L}));
        var controller = new PublicAvailabilityController(
                properties, types, rooms, reservations, "LV_TEST", 30);

        var response = controller.getAvailability(start, end);
        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getHeaders().getCacheControl()).contains("no-store");
        assertThat(response.getBody().instantBookingEnabled()).isFalse();
        assertThat(response.getBody().paymentTerms().advancePercent()).isEqualTo(30);
        assertThat(response.getBody().paymentTerms().remainingPercent()).isEqualTo(70);
        assertThat(response.getBody().rooms()).hasSize(1);
        assertThat(response.getBody().rooms().get(0).availableUnits()).isEqualTo(2);
        verify(properties).findByCode("LV_TEST");
        verify(reservations).findActiveDemandIntervals(eq(propertyId), eq(typeId),
                eq(List.of(ReservationStatus.PENDING, ReservationStatus.CONFIRMED,
                        ReservationStatus.CHECKED_IN)));
    }

    @Test
    void missingConfiguredPropertyDoesNotReturnAnyInventory() {
        var controller = new PublicAvailabilityController(
                mock(PropertyRepository.class), mock(RoomTypeRepository.class),
                mock(RoomRepository.class), mock(ReservationRoomRepository.class), "", 40);
        LocalDate start = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
        assertThat(controller.getAvailability(start, start.plusDays(2)).getStatusCode().value())
                .isEqualTo(503);
    }

    @Test
    void invalidDateRangeIsRejectedBeforeQueryingDatabase() {
        PropertyRepository properties = mock(PropertyRepository.class);
        var controller = new PublicAvailabilityController(
                properties, mock(RoomTypeRepository.class),
                mock(RoomRepository.class), mock(ReservationRoomRepository.class), "LV_TEST", 30);
        LocalDate start = LocalDate.now(ZoneId.of("Asia/Kolkata"));
        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> controller.getAvailability(start, start))
                .isInstanceOf(com.homestay.pms_backend.exception.BusinessValidationException.class);
        verifyNoInteractions(properties);
    }

}
