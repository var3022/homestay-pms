package com.homestay.pms_backend.service;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PublicBookingQuoteSignerTest {
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final byte[] SECRET = "test-only-32-byte-random-token-key-change".getBytes(StandardCharsets.UTF_8);
    private static final UUID PROPERTY = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private final PublicBookingQuoteSigner signer = new PublicBookingQuoteSigner(
            SECRET, Clock.fixed(NOW, ZoneOffset.UTC));

    private PublicBookingQuoteSigner.Quote quote(Instant expiry) {
        return new PublicBookingQuoteSigner.Quote(
                UUID.randomUUID(), PROPERTY, UUID.randomUUID(),
                LocalDate.of(2026, 12, 13), LocalDate.of(2026, 12, 15),
                1, 2, "ROOM_ONLY", PublicBookingPaymentAmounts.Selection.ADVANCE,
                new BigDecimal("3000.00"), new BigDecimal("900.00"),
                new BigDecimal("2100.00"), expiry);
    }

    @Test
    void signsAndVerifiesScopedThirtyPercentAdvanceQuote() {
        var original = quote(NOW.plusSeconds(600));
        String token = signer.sign(original);
        assertThat(signer.verify(token, PROPERTY)).isEqualTo(original);
        assertThat(token).doesNotContain("3000.00").doesNotContain("900.00");
    }

    @Test
    void rejectsTamperedAmountsWithoutLeakingClaimData() {
        String token = signer.sign(quote(NOW.plusSeconds(600)));
        String[] parts = token.split("\\.");
        String original = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        String tampered = original.replace("900.00", "100.00");
        String forged = Base64.getUrlEncoder().withoutPadding().encodeToString(
                tampered.getBytes(StandardCharsets.UTF_8)) + "." + parts[1];
        assertThatThrownBy(() -> signer.verify(forged, PROPERTY))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("signature");
    }

    @Test
    void rejectsCrossPropertyUsage() {
        String token = signer.sign(quote(NOW.plusSeconds(600)));
        assertThatThrownBy(() -> signer.verify(token, OTHER))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsExpiredTokens() {
        var token = signer.sign(quote(NOW.plusSeconds(10)));
        var later = new PublicBookingQuoteSigner(
                SECRET, Clock.fixed(NOW.plusSeconds(11), ZoneOffset.UTC));
        assertThatThrownBy(() -> later.verify(token, PROPERTY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void refusesExcessiveQuoteValidityAndWeakKeys() {
        assertThatThrownBy(() -> signer.sign(quote(NOW.plusSeconds(901))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PublicBookingQuoteSigner(
                new byte[10], Clock.fixed(NOW, ZoneOffset.UTC)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsArbitraryAmountSplitsEvenWithValidServerSignature() {
        var q = quote(NOW.plusSeconds(60));
        var inconsistent = new PublicBookingQuoteSigner.Quote(
                q.quoteId(), q.propertyId(), q.roomTypeId(), q.checkIn(), q.checkOut(),
                q.roomQuantity(), q.guests(), q.packageCode(), q.paymentChoice(), q.total(),
                new BigDecimal("900.01"), q.balanceAfterCheckIn(), q.expiresAt());
        assertThatThrownBy(() -> signer.sign(inconsistent))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsTamperedPackageAndGuestCount() {
        String token = signer.sign(quote(NOW.plusSeconds(600)));
        String[] parts = token.split("\\\\.");
        String contents = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
        String changedPackage = contents.replace("ROOM_ONLY", "FULL_BOARD");
        String changedGuests = contents.replace("|2|ROOM_ONLY|", "|3|ROOM_ONLY|");
        for (String tampered : new String[]{changedPackage, changedGuests}) {
            String forged = Base64.getUrlEncoder().withoutPadding()
                    .encodeToString(tampered.getBytes(StandardCharsets.UTF_8)) + "." + parts[1];
            assertThatThrownBy(() -> signer.verify(forged, PROPERTY))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void rejectsBadTokenShapeAndNull() {
        assertThatThrownBy(() -> signer.verify(null, PROPERTY))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> signer.verify("anything", PROPERTY))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
