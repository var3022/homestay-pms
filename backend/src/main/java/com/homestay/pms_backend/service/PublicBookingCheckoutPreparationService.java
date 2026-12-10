package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.PublicBookingHold;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;
import java.util.UUID;

/**
 * INTERNAL ONLY: quotes from approved nightly tariffs and acquires the
 * corresponding inventory hold within one database transaction.
 *
 * Not exposed to public HTTP. No guest, reservation, gateway order or payment
 * record is created. Checkout confirmation must still verify payment, hold,
 * inventory, guest identity and accounting before changing reservation state.
 */
@Service
@ConditionalOnProperty(prefix = "public.booking", name = "holds-enabled", havingValue = "true")
public class PublicBookingCheckoutPreparationService {

    public record CheckoutPreparation(
            UUID holdId,
            String signedQuote,
            PublicBookingRateEngine.StayPrice price,
            PublicBookingPaymentAmounts.Amounts payment,
            Instant expiresAt) {}

    private final PublicBookingApprovedQuoteService quoteService;
    private final PublicBookingHoldService holdService;

    public PublicBookingCheckoutPreparationService(
            PublicBookingApprovedQuoteService quoteService,
            PublicBookingHoldService holdService) {
        this.quoteService = Objects.requireNonNull(quoteService);
        this.holdService = Objects.requireNonNull(holdService);
    }

    @Transactional
    public CheckoutPreparation prepare(
            UUID trustedPropertyId, UUID trustedRoomTypeId,
            String packageCode, LocalDate checkIn, LocalDate checkOut,
            int guests, int quantity,
            PublicBookingPaymentAmounts.Selection paymentChoice) {
        // Tariff and tax values are retrieved from the server-controlled DB.
        // The hold then serializes with staff reservations on the room type row.
        var quoted = quoteService.prepare(
                trustedPropertyId, trustedRoomTypeId, packageCode,
                checkIn, checkOut, guests, quantity, paymentChoice);
        PublicBookingHold hold = holdService.hold(
                quoted.signedQuote(), trustedPropertyId);
        if (hold.getId() == null) {
            throw new IllegalStateException("A persisted hold ID is required.");
        }
        return new CheckoutPreparation(hold.getId(), quoted.signedQuote(),
                quoted.price(), quoted.payment(), quoted.expiresAt());
    }
}
