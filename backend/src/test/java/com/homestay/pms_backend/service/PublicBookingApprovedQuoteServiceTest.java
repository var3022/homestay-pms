package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PublicBookingApprovedQuoteServiceTest {
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);
    private static final UUID PROPERTY = UUID.randomUUID();
    private static final UUID TYPE = UUID.randomUUID();
    private static final LocalDate CHECK_IN = LocalDate.of(2026, 12, 13);
    private static final LocalDate CHECK_OUT = CHECK_IN.plusDays(2);

    private final PublicBookingApprovedRateService rates =
            mock(PublicBookingApprovedRateService.class);
    private final RoomTypeRepository types = mock(RoomTypeRepository.class);
    private final PublicBookingQuoteSigner signer = new PublicBookingQuoteSigner(
            "test-only-secret-never-use-in-production-2026"
                    .getBytes(StandardCharsets.UTF_8), CLOCK);
    private final PublicBookingApprovedQuoteService service =
            new PublicBookingApprovedQuoteService(rates, types, signer, CLOCK, 30);

    @BeforeEach
    void ready() {
        RoomType type = new RoomType();
        type.setId(TYPE);
        type.setPropertyId(PROPERTY);
        type.setActive(true);
        type.setBaseOccupancy(2);
        type.setMaxOccupancy(3);
        when(types.findById(TYPE)).thenReturn(Optional.of(type));
    }

    private void quotedTotal(String amount) {
        when(rates.priceApprovedStay(PROPERTY, TYPE, "ROOM_ONLY",
                CHECK_IN, CHECK_OUT, 2, 1))
                .thenReturn(new PublicBookingRateEngine.StayPrice(
                        2, 2, 1, new BigDecimal(amount), BigDecimal.ZERO,
                        new BigDecimal(amount), BigDecimal.ZERO,
                        new BigDecimal(amount)));
    }

    @Test
    void approvedNightlyTotalBecomesSignedThirtyPercentQuote() {
        quotedTotal("3450.00");
        var result = service.prepare(PROPERTY, TYPE, "ROOM_ONLY", CHECK_IN,
                CHECK_OUT, 2, 1, PublicBookingPaymentAmounts.Selection.ADVANCE);
        var verified = signer.verify(result.signedQuote(), PROPERTY);
        assertThat(verified.total()).isEqualByComparingTo("3450.00");
        assertThat(verified.payableNow()).isEqualByComparingTo("1035.00");
        assertThat(verified.balanceAfterCheckIn()).isEqualByComparingTo("2415.00");
        assertThat(verified.packageCode()).isEqualTo("ROOM_ONLY");
        assertThat(verified.guests()).isEqualTo(2);
        assertThat(result.expiresAt()).isEqualTo(CLOCK.instant().plusSeconds(600));
        verify(rates).priceApprovedStay(PROPERTY, TYPE, "ROOM_ONLY",
                CHECK_IN, CHECK_OUT, 2, 1);
    }

    @Test
    void customerCanChooseFullPaymentInstead() {
        quotedTotal("3450.00");
        var result = service.prepare(PROPERTY, TYPE, "ROOM_ONLY", CHECK_IN,
                CHECK_OUT, 2, 1, PublicBookingPaymentAmounts.Selection.FULL);
        assertThat(result.payment().payableNow()).isEqualByComparingTo("3450.00");
        assertThat(result.payment().payableAfterCheckIn()).isZero();
    }

    @Test
    void checkInWithinTwoDaysCannotUseAdvanceEvenWithApprovedRates() {
        LocalDate near = LocalDate.of(2026,12,12);
        when(rates.priceApprovedStay(PROPERTY, TYPE, "ROOM_ONLY", near,
                near.plusDays(1), 2, 1))
                .thenReturn(new PublicBookingRateEngine.StayPrice(
                        1, 2, 1, new BigDecimal("1000.00"), BigDecimal.ZERO,
                        new BigDecimal("1000.00"), BigDecimal.ZERO,
                        new BigDecimal("1000.00")));
        assertThatThrownBy(() -> service.prepare(PROPERTY, TYPE, "ROOM_ONLY",
                near, near.plusDays(1), 2, 1,
                PublicBookingPaymentAmounts.Selection.ADVANCE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void missingTariffPreventsAnySignedQuote() {
        when(rates.priceApprovedStay(PROPERTY, TYPE, "ROOM_ONLY",
                CHECK_IN, CHECK_OUT, 2, 1))
                .thenThrow(new IllegalStateException("Approved rates missing"));
        assertThatThrownBy(() -> service.prepare(PROPERTY, TYPE, "ROOM_ONLY",
                CHECK_IN, CHECK_OUT, 2, 1, PublicBookingPaymentAmounts.Selection.FULL))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void inactiveOrForeignRoomTypeFailsBeforePricing() {
        RoomType other = new RoomType();
        other.setPropertyId(UUID.randomUUID());
        other.setActive(true);
        when(types.findById(TYPE)).thenReturn(Optional.of(other));
        assertThatThrownBy(() -> service.prepare(PROPERTY, TYPE, "ROOM_ONLY",
                CHECK_IN, CHECK_OUT, 2, 1, PublicBookingPaymentAmounts.Selection.FULL))
                .isInstanceOf(BusinessValidationException.class);
        verifyNoInteractions(rates);
    }
}
