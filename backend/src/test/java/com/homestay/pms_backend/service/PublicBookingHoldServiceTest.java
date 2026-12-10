package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.PublicBookingHold;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.PublicBookingHoldRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class PublicBookingHoldServiceTest {
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final byte[] KEY =
            "test-only-strong-secret-for-booking-holds-2026".getBytes(StandardCharsets.UTF_8);
    private static final UUID PROPERTY = UUID.randomUUID();
    private static final UUID TYPE = UUID.randomUUID();
    private static final UUID QUOTE = UUID.randomUUID();

    private PublicBookingHoldRepository holds;
    private ReservationRoomRepository reservations;
    private RoomTypeRepository types;
    private RoomRepository rooms;
    private PublicBookingHoldService service;
    private PublicBookingQuoteSigner signer;

    @BeforeEach
    void setUp() {
        holds = mock(PublicBookingHoldRepository.class);
        reservations = mock(ReservationRoomRepository.class);
        types = mock(RoomTypeRepository.class);
        rooms = mock(RoomRepository.class);
        signer = new PublicBookingQuoteSigner(KEY, CLOCK);
        service = new PublicBookingHoldService(holds, reservations, types, rooms, signer, CLOCK);
        RoomType type = new RoomType();
        type.setId(TYPE);
        type.setPropertyId(PROPERTY);
        type.setActive(true);
        when(types.findByIdForUpdate(TYPE)).thenReturn(Optional.of(type));
    }

    private String token() {
        return signer.sign(new PublicBookingQuoteSigner.Quote(
                QUOTE, PROPERTY, TYPE, LocalDate.of(2026, 12, 13),
                LocalDate.of(2026, 12, 15), 1, 2, "ROOM_ONLY",
                PublicBookingPaymentAmounts.Selection.ADVANCE,
                new java.math.BigDecimal("2000.00"),
                new java.math.BigDecimal("600.00"),
                new java.math.BigDecimal("1400.00"), NOW.plusSeconds(600)));
    }

    @Test
    void holdsLastRoomWhenNoExistingDemand() {
        when(holds.findByPropertyIdAndQuoteIdForUpdate(PROPERTY, QUOTE))
                .thenReturn(Optional.empty());
        when(rooms.countByPropertyIdAndRoomTypeIdAndActiveTrueAndStatusNot(
                PROPERTY, TYPE, RoomStatus.OUT_OF_SERVICE)).thenReturn(1L);
        when(reservations.findActiveDemandIntervals(eq(PROPERTY), eq(TYPE), any()))
                .thenReturn(List.of());
        when(holds.findActiveDemandIntervals(PROPERTY, TYPE, NOW)).thenReturn(List.of());
        when(holds.saveAndFlush(any())).thenAnswer(inv -> inv.getArgument(0));

        PublicBookingHold held = service.hold(token(), PROPERTY);

        assertThat(held.getQuoteId()).isEqualTo(QUOTE);
        assertThat(held.getStatus()).isEqualTo(PublicBookingHold.Status.ACTIVE);
        assertThat(held.getQuantity()).isEqualTo(1);
        verify(types).findByIdForUpdate(TYPE);
        verify(holds, times(1)).saveAndFlush(any());
    }

    @Test
    void refusesHoldWhenAnotherActiveHoldOccupiesLastRoom() {
        when(holds.findByPropertyIdAndQuoteIdForUpdate(PROPERTY, QUOTE))
                .thenReturn(Optional.empty());
        when(rooms.countByPropertyIdAndRoomTypeIdAndActiveTrueAndStatusNot(
                PROPERTY, TYPE, RoomStatus.OUT_OF_SERVICE)).thenReturn(1L);
        when(reservations.findActiveDemandIntervals(eq(PROPERTY), eq(TYPE), any()))
                .thenReturn(List.of());
        when(holds.findActiveDemandIntervals(PROPERTY, TYPE, NOW))
                .thenReturn(List.<Object[]>of(new Object[]{
                        LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 15), 1}));

        assertThatThrownBy(() -> service.hold(token(), PROPERTY))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("No room");
        verify(holds, never()).saveAndFlush(any());
    }

    @Test
    void exactQuoteRetryReturnsSameHoldRatherThanCreatingAnother() {
        PublicBookingHold prior = new PublicBookingHold();
        prior.setQuoteId(QUOTE);
        prior.setPropertyId(PROPERTY);
        prior.setRoomTypeId(TYPE);
        prior.setCheckInDate(LocalDate.of(2026, 12, 13));
        prior.setCheckOutDate(LocalDate.of(2026, 12, 15));
        prior.setQuantity(1);
        prior.setStatus(PublicBookingHold.Status.ACTIVE);
        prior.setExpiresAt(NOW.plusSeconds(600));
        when(holds.findByPropertyIdAndQuoteIdForUpdate(PROPERTY, QUOTE))
                .thenReturn(Optional.of(prior));

        assertThat(service.hold(token(), PROPERTY)).isSameAs(prior);
        verify(holds, never()).saveAndFlush(any());
    }

    @Test
    void releasedOrExpiredHoldCannotBeReactivatedByReplay() {
        PublicBookingHold prior = new PublicBookingHold();
        prior.setQuoteId(QUOTE);
        prior.setPropertyId(PROPERTY);
        prior.setRoomTypeId(TYPE);
        prior.setCheckInDate(LocalDate.of(2026, 12, 13));
        prior.setCheckOutDate(LocalDate.of(2026, 12, 15));
        prior.setQuantity(1);
        prior.setExpiresAt(NOW.plusSeconds(600));
        prior.setStatus(PublicBookingHold.Status.RELEASED);
        when(holds.findByPropertyIdAndQuoteIdForUpdate(PROPERTY, QUOTE))
                .thenReturn(Optional.of(prior));
        assertThatThrownBy(() -> service.hold(token(), PROPERTY))
                .isInstanceOf(BusinessValidationException.class);
        verify(holds, never()).saveAndFlush(any());
    }

    @Test
    void crossPropertySignedQuoteCannotAcquireInventory() {
        assertThatThrownBy(() -> service.hold(token(), UUID.randomUUID()))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(rooms, reservations);
    }
}
