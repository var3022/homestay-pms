package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.PublicBookingHold;
import com.homestay.pms_backend.exception.BusinessValidationException;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PublicBookingCheckoutPreparationServiceTest {
    private final PublicBookingApprovedQuoteService quoteService =
            mock(PublicBookingApprovedQuoteService.class);
    private final PublicBookingHoldService holdService =
            mock(PublicBookingHoldService.class);
    private final PublicBookingCheckoutPreparationService service =
            new PublicBookingCheckoutPreparationService(quoteService, holdService);

    private static final UUID PROPERTY = UUID.randomUUID();
    private static final UUID ROOM = UUID.randomUUID();
    private static final LocalDate CHECK_IN = LocalDate.of(2027, 1, 8);
    private static final LocalDate CHECK_OUT = CHECK_IN.plusDays(2);

    @Test
    void createsHoldAgainstExactServerIssuedQuote() {
        var price = new PublicBookingRateEngine.StayPrice(
                2, 2, 1, new BigDecimal("2000.00"), BigDecimal.ZERO,
                new BigDecimal("2000.00"), BigDecimal.ZERO,
                new BigDecimal("2000.00"));
        var payment = new PublicBookingPaymentAmounts.Amounts(
                new BigDecimal("2000.00"), new BigDecimal("600.00"),
                new BigDecimal("1400.00"), PublicBookingPaymentAmounts.Selection.ADVANCE);
        Instant expiry = Instant.parse("2027-01-07T12:10:00Z");
        var quote = new PublicBookingApprovedQuoteService.PreparedQuote(
                price, payment, "signed-server-quote", expiry);
        when(quoteService.prepare(PROPERTY, ROOM, "ROOM_ONLY", CHECK_IN,
                CHECK_OUT, 2, 1, PublicBookingPaymentAmounts.Selection.ADVANCE))
                .thenReturn(quote);
        PublicBookingHold hold = new PublicBookingHold();
        hold.setId(UUID.randomUUID());
        when(holdService.hold("signed-server-quote", PROPERTY)).thenReturn(hold);

        var response = service.prepare(PROPERTY, ROOM, "ROOM_ONLY",
                CHECK_IN, CHECK_OUT, 2, 1,
                PublicBookingPaymentAmounts.Selection.ADVANCE);

        assertThat(response.holdId()).isEqualTo(hold.getId());
        assertThat(response.payment().payableNow()).isEqualByComparingTo("600.00");
        assertThat(response.payment().payableAfterCheckIn()).isEqualByComparingTo("1400.00");
        verify(holdService).hold("signed-server-quote", PROPERTY);
    }

    @Test
    void unavailableRoomNeverYieldsCheckoutPreparation() {
        when(quoteService.prepare(any(), any(), anyString(), any(), any(),
                anyInt(), anyInt(), any())).thenReturn(
                        new PublicBookingApprovedQuoteService.PreparedQuote(
                                null, null, "signed-server-quote", Instant.now().plusSeconds(300)));
        when(holdService.hold("signed-server-quote", PROPERTY))
                .thenThrow(new BusinessValidationException("No room remains available"));
        assertThatThrownBy(() -> service.prepare(PROPERTY, ROOM, "ROOM_ONLY",
                CHECK_IN, CHECK_OUT, 2, 1, PublicBookingPaymentAmounts.Selection.FULL))
                .isInstanceOf(BusinessValidationException.class);
    }
}
