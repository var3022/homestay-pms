package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.PublicBookingHold;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.PublicBookingHoldRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * INTERNAL ONLY. Reserves one durable idempotency key per property, then
 * prepares an approved-rate quote and hold within the SAME DB transaction.
 *
 * A conflicting transaction serializes on the unique index. A replay of the
 * same request returns the exact original quote/hold; a changed request or
 * expired/released hold is rejected. No public endpoint or payment is created.
 */
@Service
@ConditionalOnProperty(prefix = "public.booking", name = "holds-enabled", havingValue = "true")
public class PublicBookingIdempotentCheckoutService {
    private final JdbcTemplate jdbc;
    private final PublicBookingCheckoutPreparationService preparation;
    private final PublicBookingHoldRepository holds;
    private final PublicBookingQuoteSigner signer;
    private final Clock clock;

    @Autowired
    public PublicBookingIdempotentCheckoutService(JdbcTemplate jdbc,
            PublicBookingCheckoutPreparationService preparation,
            PublicBookingHoldRepository holds, PublicBookingQuoteSigner signer) {
        this(jdbc, preparation, holds, signer, Clock.systemUTC());
    }

    PublicBookingIdempotentCheckoutService(JdbcTemplate jdbc,
            PublicBookingCheckoutPreparationService preparation,
            PublicBookingHoldRepository holds, PublicBookingQuoteSigner signer,
            Clock clock) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.preparation = Objects.requireNonNull(preparation);
        this.holds = Objects.requireNonNull(holds);
        this.signer = Objects.requireNonNull(signer);
        this.clock = Objects.requireNonNull(clock);
    }

    @Transactional
    public PublicBookingCheckoutPreparationService.CheckoutPreparation prepare(
            UUID trustedPropertyId, UUID trustedRoomTypeId, String packageCode,
            LocalDate checkIn, LocalDate checkOut, int guests, int quantity,
            PublicBookingPaymentAmounts.Selection selection, String idempotencyKey) {
        if (trustedPropertyId == null || trustedRoomTypeId == null
                || packageCode == null || !packageCode.matches("[A-Za-z0-9_-]{1,60}")
                || checkIn == null || checkOut == null || selection == null
                || quantity < 1 || quantity > 10 || guests < 1 || guests > 30
                || idempotencyKey == null || !idempotencyKey.matches("[A-Za-z0-9_-]{16,128}")) {
            throw new IllegalArgumentException("Valid booking details and an idempotency key are required.");
        }

        String keyHash = sha256(idempotencyKey);
        String fingerprint = sha256(String.join("|",
                trustedPropertyId.toString(), trustedRoomTypeId.toString(),
                packageCode, checkIn.toString(), checkOut.toString(),
                Integer.toString(guests), Integer.toString(quantity), selection.name()));

        // PostgreSQL UNIQUE constraint is the concurrency gate. Failed quote
        // preparation rolls back this insert, allowing safe client retries.
        int inserted = jdbc.update("""
            INSERT INTO public_booking_checkout_sessions
                (property_id, request_key_hash, request_fingerprint, status)
            VALUES (?, ?, ?, 'PREPARING')
            ON CONFLICT (property_id, request_key_hash) DO NOTHING
            """, trustedPropertyId, keyHash, fingerprint);
        if (inserted == 1) {
            var prepared = preparation.prepare(trustedPropertyId, trustedRoomTypeId,
                    packageCode, checkIn, checkOut, guests, quantity, selection);
            var quote = signer.verify(prepared.signedQuote(), trustedPropertyId);
            if (quote.roomTypeId().equals(trustedRoomTypeId)
                    && quote.guests() == guests && quote.roomQuantity() == quantity
                    && quote.packageCode().equals(packageCode)
                    && quote.checkIn().equals(checkIn)
                    && quote.checkOut().equals(checkOut)
                    && quote.paymentChoice() == selection
                    && prepared.expiresAt().equals(quote.expiresAt())) {
                // Trusted quote matches original request, and hold must match.
                var held = holds.findByPropertyIdAndQuoteId(trustedPropertyId, quote.quoteId())
                        .orElseThrow(() -> new IllegalStateException("Checkout hold was not persisted."));
                if (!held.getId().equals(prepared.holdId())
                        || held.getStatus() != PublicBookingHold.Status.ACTIVE
                        || !held.getExpiresAt().isAfter(clock.instant())) {
                    throw new IllegalStateException("Checkout hold is not active.");
                }
                var price = prepared.price();
                var payment = prepared.payment();
                int changed = jdbc.update("""
                    UPDATE public_booking_checkout_sessions SET
                      status = 'HELD', hold_id = ?, signed_quote = ?,
                      accommodation = ?, extras = ?, taxable_subtotal = ?,
                      tax = ?, total = ?, payable_now = ?, balance_after_checkin = ?,
                      expires_at = ?
                    WHERE property_id = ? AND request_key_hash = ?
                      AND status = 'PREPARING'
                    """, prepared.holdId(), prepared.signedQuote(),
                        price.accommodation(), price.extras(), price.taxableSubtotal(),
                        price.tax(), payment.total(), payment.payableNow(),
                        payment.payableAfterCheckIn(), java.sql.Timestamp.from(prepared.expiresAt()),
                        trustedPropertyId, keyHash);
                if (changed != 1) {
                    throw new IllegalStateException("Checkout state changed unexpectedly.");
                }
                return prepared;
            }
            throw new IllegalStateException("Checkout quote is inconsistent with requested stay.");
        }

        var previous = jdbc.query("""
                SELECT request_fingerprint, status, hold_id, signed_quote,
                       accommodation, extras, taxable_subtotal, tax, total,
                       payable_now, balance_after_checkin, expires_at
                FROM public_booking_checkout_sessions
                WHERE property_id = ? AND request_key_hash = ?
                FOR UPDATE
                """, (rs, n) -> new Snapshot(
                rs.getString("request_fingerprint").trim(), rs.getString("status"),
                (UUID)rs.getObject("hold_id"), rs.getString("signed_quote"),
                rs.getBigDecimal("accommodation"), rs.getBigDecimal("extras"),
                rs.getBigDecimal("taxable_subtotal"), rs.getBigDecimal("tax"),
                rs.getBigDecimal("total"), rs.getBigDecimal("payable_now"),
                rs.getBigDecimal("balance_after_checkin"),
                rs.getTimestamp("expires_at") == null ? null :
                        rs.getTimestamp("expires_at").toInstant()),
                trustedPropertyId, keyHash);
        if (previous.size() != 1) {
            throw new IllegalStateException("Checkout idempotency record is missing.");
        }
        Snapshot original = previous.get(0);
        if (!original.fingerprint.equals(fingerprint)) {
            throw new BusinessValidationException("Idempotency key already belongs to another booking request.");
        }
        if (!"HELD".equals(original.status) || original.expires == null
                || !original.expires.isAfter(clock.instant())) {
            throw new BusinessValidationException("Previous checkout is no longer active; start a new checkout.");
        }
        var signed = signer.verify(original.token, trustedPropertyId);
        if (signed.roomTypeId().equals(trustedRoomTypeId)
                && signed.guests() == guests && signed.roomQuantity() == quantity
                && signed.packageCode().equals(packageCode)
                && signed.checkIn().equals(checkIn) && signed.checkOut().equals(checkOut)
                && signed.paymentChoice() == selection
                && signed.expiresAt().equals(original.expires)
                && signed.total().compareTo(original.total) == 0
                && signed.payableNow().compareTo(original.now) == 0
                && signed.balanceAfterCheckIn().compareTo(original.later) == 0) {
            var existingHold = holds.findByPropertyIdAndQuoteId(trustedPropertyId, signed.quoteId())
                    .orElseThrow(() -> new BusinessValidationException("Previous checkout hold is missing."));
            if (!existingHold.getId().equals(original.holdId)
                    || existingHold.getStatus() != PublicBookingHold.Status.ACTIVE
                    || !existingHold.getExpiresAt().isAfter(clock.instant())
                    || !existingHold.getExpiresAt().equals(original.expires)) {
                throw new BusinessValidationException("Previous checkout hold is no longer active.");
            }
            var price = new PublicBookingRateEngine.StayPrice(
                    Math.toIntExact(java.time.temporal.ChronoUnit.DAYS.between(checkIn, checkOut)),
                    guests, quantity, original.accommodation, original.extras,
                    original.taxable, original.tax, original.total);
            var payment = new PublicBookingPaymentAmounts.Amounts(
                    original.total, original.now, original.later, selection);
            return new PublicBookingCheckoutPreparationService.CheckoutPreparation(
                    original.holdId, original.token, price, payment, original.expires);
        }
        throw new BusinessValidationException("Checkout request no longer matches its signed quote.");
    }

    private record Snapshot(String fingerprint, String status, UUID holdId, String token,
                            BigDecimal accommodation, BigDecimal extras, BigDecimal taxable,
                            BigDecimal tax, BigDecimal total, BigDecimal now,
                            BigDecimal later, Instant expires) {}

    private static String sha256(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(input.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (Exception ex) {
            throw new IllegalStateException("Checkout request fingerprint unavailable.", ex);
        }
    }
}
