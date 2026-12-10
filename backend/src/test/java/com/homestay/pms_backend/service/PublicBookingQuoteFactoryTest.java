package com.homestay.pms_backend.service;

import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicBookingQuoteFactoryTest {
    private static final Instant NOW = Instant.parse("2026-12-10T09:30:00Z");
    private static final Clock CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID PROPERTY = UUID.randomUUID();
    private static final UUID ROOM = UUID.randomUUID();
    private static final PublicBookingQuoteSigner SIGNER = new PublicBookingQuoteSigner(
            "test-only-private-quote-key-not-for-prod-32".getBytes(StandardCharsets.UTF_8), CLOCK);
    private static final LocalDate CHECK_IN = LocalDate.of(2026, 12, 13);
    private static final LocalDate CHECK_OUT = LocalDate.of(2026, 12, 15);

    private static PublicBookingRateEngine.ApprovedTariff approvedTariff() {
        return new PublicBookingRateEngine.ApprovedTariff(
                "LA_VIVANTE", "STANDARD", "ROOM_ONLY",
                LocalDate.of(2026, 12, 1), LocalDate.of(2027, 1, 1),
                new BigDecimal("1000.00"), new BigDecimal("300.00"),
                2, 3, new BigDecimal("0"));
    }

    private static PublicBookingQuoteFactory factory() {
        return new PublicBookingQuoteFactory(SIGNER, CLOCK, 30);
    }

    @Test
    void signedThirtyPercentPaymentPlanCannotChangeClientSide() {
        var prepared = factory().prepare(PROPERTY, ROOM, approvedTariff(),
                "LA_VIVANTE", "STANDARD", "ROOM_ONLY", CHECK_IN, CHECK_OUT,
                2, 1, PublicBookingPaymentAmounts.Selection.ADVANCE);
        assertThat(prepared.price().total()).isEqualByComparingTo("2000.00");
        assertThat(prepared.payment().payableNow()).isEqualByComparingTo("600.00");
        assertThat(prepared.payment().payableAfterCheckIn()).isEqualByComparingTo("1400.00");
        var verified = SIGNER.verify(prepared.signedQuote(), PROPERTY);
        assertThat(verified.payableNow()).isEqualByComparingTo("600.00");
        assertThat(verified.expiresAt()).isEqualTo(NOW.plusSeconds(600));
    }

    @Test
    void eligibleCustomerCanChooseFullPayment() {
        var prepared = factory().prepare(PROPERTY, ROOM, approvedTariff(),
                "LA_VIVANTE", "STANDARD", "ROOM_ONLY", CHECK_IN, CHECK_OUT,
                2, 1, PublicBookingPaymentAmounts.Selection.FULL);
        assertThat(prepared.payment().payableNow()).isEqualByComparingTo("2000.00");
        assertThat(prepared.payment().payableAfterCheckIn()).isZero();
    }

    @Test
    void nearTermCustomerCannotSelectAdvance() {
        var near = LocalDate.of(2026, 12, 12);
        assertThatThrownBy(() -> factory().prepare(PROPERTY, ROOM, approvedTariff(),
                "LA_VIVANTE", "STANDARD", "ROOM_ONLY", near, near.plusDays(1),
                2, 1, PublicBookingPaymentAmounts.Selection.ADVANCE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void mismatchedServerTariffPropertyFailsClosed() {
        assertThatThrownBy(() -> factory().prepare(PROPERTY, ROOM, approvedTariff(),
                "FORGED_PROPERTY", "STANDARD", "ROOM_ONLY", CHECK_IN, CHECK_OUT,
                2, 1, PublicBookingPaymentAmounts.Selection.ADVANCE))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
