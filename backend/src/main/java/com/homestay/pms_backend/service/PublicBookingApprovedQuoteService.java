package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Objects;
import java.util.UUID;

/**
 * Internal only. Creates an integrity-protected quote from database-approved
 * nightly rates, never browser-supplied price/tax/advance figures.
 *
 * This does NOT hold inventory, create a guest, initiate payment or confirm
 * a reservation. Do not expose as a public endpoint before abuse controls,
 * durable quote snapshots and hold-to-payment lifecycle are complete.
 */
@Service
@ConditionalOnProperty(prefix = "public.booking", name = "holds-enabled", havingValue = "true")
public class PublicBookingApprovedQuoteService {
    private static final ZoneId PROPERTY_ZONE = ZoneId.of("Asia/Kolkata");
    private static final int TTL_SECONDS = 10 * 60;

    private final PublicBookingApprovedRateService approvedRates;
    private final RoomTypeRepository roomTypes;
    private final PublicBookingQuoteSigner signer;
    private final Clock clock;
    private final int advancePercent;

    @Autowired
    public PublicBookingApprovedQuoteService(
            PublicBookingApprovedRateService approvedRates,
            RoomTypeRepository roomTypes,
            PublicBookingQuoteSigner signer,
            @Value("${public.booking.advance-percent:30}") int advancePercent) {
        this(approvedRates, roomTypes, signer, Clock.systemUTC(), advancePercent);
    }

    PublicBookingApprovedQuoteService(
            PublicBookingApprovedRateService approvedRates,
            RoomTypeRepository roomTypes,
            PublicBookingQuoteSigner signer,
            Clock clock, int advancePercent) {
        this.approvedRates = Objects.requireNonNull(approvedRates);
        this.roomTypes = Objects.requireNonNull(roomTypes);
        this.signer = Objects.requireNonNull(signer);
        this.clock = Objects.requireNonNull(clock);
        this.advancePercent = advancePercent;
    }

    public record PreparedQuote(
            PublicBookingRateEngine.StayPrice price,
            PublicBookingPaymentAmounts.Amounts payment,
            String signedQuote, Instant expiresAt) {}

    @Transactional(readOnly = true)
    public PreparedQuote prepare(UUID trustedPropertyId, UUID trustedRoomTypeId,
                                 String packageCode, LocalDate checkIn,
                                 LocalDate checkOut, int guests, int quantity,
                                 PublicBookingPaymentAmounts.Selection selection) {
        if (trustedPropertyId == null || trustedRoomTypeId == null
                || checkIn == null || checkOut == null
                || checkIn.isBefore(LocalDate.now(clock.withZone(PROPERTY_ZONE)))
                || !checkOut.isAfter(checkIn)
                || ChronoUnit.DAYS.between(checkIn, checkOut) > 60) {
            throw new BusinessValidationException("The requested stay dates are not eligible.");
        }

        RoomType roomType = roomTypes.findById(trustedRoomTypeId)
                .orElseThrow(() -> new BusinessValidationException("Room category is unavailable."));
        if (!roomType.isActive() || !trustedPropertyId.equals(roomType.getPropertyId())) {
            throw new BusinessValidationException("Room category is unavailable for this property.");
        }
        if (roomType.getBaseOccupancy() == null || roomType.getMaxOccupancy() == null
                || guests < 1 || quantity < 1
                || guests > roomType.getMaxOccupancy() * quantity) {
            throw new BusinessValidationException("Guest count exceeds room category occupancy.");
        }

        var price = approvedRates.priceApprovedStay(
                trustedPropertyId, trustedRoomTypeId, packageCode,
                checkIn, checkOut, guests, quantity);
        var terms = PublicBookingPaymentPolicy.forCheckIn(
                LocalDate.now(clock.withZone(PROPERTY_ZONE)), checkIn, advancePercent);
        var payment = PublicBookingPaymentAmounts.calculate(
                price.total(), terms, selection);

        Instant expiry = clock.instant().plusSeconds(TTL_SECONDS)
                .truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        var quote = new PublicBookingQuoteSigner.Quote(
                UUID.randomUUID(), trustedPropertyId, trustedRoomTypeId,
                checkIn, checkOut, quantity, guests, packageCode, selection,
                payment.total(), payment.payableNow(),
                payment.payableAfterCheckIn(), expiry);
        return new PreparedQuote(price, payment, signer.sign(quote), expiry);
    }
}
