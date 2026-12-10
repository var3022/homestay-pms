package com.homestay.pms_backend.service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Objects;
import java.util.UUID;

/**
 * Server-side price + payment choice + integrity pipeline.
 *
 * Safe only when called with an OPERATOR-APPROVED server tariff, fixed property
 * identity and room-type UUID loaded by the server. Never pass a tariff, totals,
 * UUIDs or signing key from a customer request. No booking/payment is created.
 */
public final class PublicBookingQuoteFactory {
    private static final ZoneId PROPERTY_ZONE = ZoneId.of("Asia/Kolkata");
    private static final long TTL_SECONDS = 10 * 60;

    public record PreparedQuote(PublicBookingRateEngine.StayPrice price,
                                PublicBookingPaymentAmounts.Amounts payment,
                                String signedQuote, Instant expiresAt) {}

    private final PublicBookingQuoteSigner signer;
    private final Clock clock;
    private final int advancePercent;

    public PublicBookingQuoteFactory(PublicBookingQuoteSigner signer, Clock clock, int advancePercent) {
        this.signer = Objects.requireNonNull(signer);
        this.clock = Objects.requireNonNull(clock);
        this.advancePercent = advancePercent;
    }

    public PreparedQuote prepare(UUID propertyId, UUID roomTypeId,
                                 PublicBookingRateEngine.ApprovedTariff approvedTariff,
                                 String expectedPropertyCode, String expectedRoomCode,
                                 String expectedPackageCode, LocalDate checkIn,
                                 LocalDate checkOut, int guests, int quantity,
                                 PublicBookingPaymentAmounts.Selection selection) {
        Objects.requireNonNull(propertyId, "Server property identity required");
        Objects.requireNonNull(roomTypeId, "Server room type identity required");
        LocalDate bookedOn = LocalDate.now(clock.withZone(PROPERTY_ZONE));
        if (checkIn == null || checkIn.isBefore(bookedOn)) {
            throw new IllegalArgumentException("Booking check-in cannot be in the past.");
        }
        PublicBookingRateEngine.StayPrice price = PublicBookingRateEngine.price(
                approvedTariff, expectedPropertyCode, expectedRoomCode, expectedPackageCode,
                checkIn, checkOut, guests, quantity);
        var terms = PublicBookingPaymentPolicy.forCheckIn(bookedOn, checkIn, advancePercent);
        var amounts = PublicBookingPaymentAmounts.calculate(price.total(), terms, selection);
        Instant expiresAt = clock.instant().plusSeconds(TTL_SECONDS);
        var quote = new PublicBookingQuoteSigner.Quote(
                UUID.randomUUID(), propertyId, roomTypeId, checkIn, checkOut,
                quantity, guests, expectedPackageCode, selection, amounts.total(), amounts.payableNow(),
                amounts.payableAfterCheckIn(), expiresAt);
        return new PreparedQuote(price, amounts, signer.sign(quote), expiresAt);
    }
}
