package com.homestay.pms_backend.service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.Objects;
import java.util.UUID;

/**
 * Server-side binding of an AUTHORIZED quote to a guest's intended payment.
 *
 * This cannot price a room: totals MUST come from a server-owned approved tariff
 * and tax calculation (not from request body, static website or client amount).
 * Token issuance is intentionally NOT exposed as a public endpoint until that
 * pricing source, hold service and payment verification are implemented.
 *
 * Tokens are integrity-protected, not encrypted; do not include guest PII.
 */
public final class PublicBookingQuoteSigner {
    private static final String VERSION = "LVQ2";
    private static final String ALGORITHM = "HmacSHA256";
    private static final int MAX_LIFETIME_SECONDS = 15 * 60;
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    public record Quote(UUID quoteId, UUID propertyId, UUID roomTypeId,
                        LocalDate checkIn, LocalDate checkOut, int roomQuantity,
                        int guests, String packageCode,
                        PublicBookingPaymentAmounts.Selection paymentChoice,
                        BigDecimal total, BigDecimal payableNow,
                        BigDecimal balanceAfterCheckIn, Instant expiresAt) {}

    private final byte[] secret;
    private final Clock clock;

    public PublicBookingQuoteSigner(byte[] secret, Clock clock) {
        if (secret == null || secret.length < 32) {
            throw new IllegalArgumentException("Quote signing secret must contain at least 32 random bytes.");
        }
        this.secret = secret.clone();
        this.clock = Objects.requireNonNull(clock);
    }

    public String sign(Quote quote) {
        Objects.requireNonNull(quote);
        validate(quote, true);
        String payload = String.join("|",
                VERSION, quote.quoteId().toString(), quote.propertyId().toString(),
                quote.roomTypeId().toString(), quote.checkIn().toString(),
                quote.checkOut().toString(), Integer.toString(quote.roomQuantity()),
                Integer.toString(quote.guests()), quote.packageCode(),
                quote.paymentChoice().name(), money(quote.total()),
                money(quote.payableNow()), money(quote.balanceAfterCheckIn()),
                Long.toString(quote.expiresAt().getEpochSecond()));
        byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
        return ENCODER.encodeToString(bytes) + "." + ENCODER.encodeToString(hmac(bytes));
    }

    public Quote verify(String token, UUID expectedPropertyId) {
        Objects.requireNonNull(expectedPropertyId);
        if (token == null || token.length() > 2048) {
            throw new IllegalArgumentException("Missing or oversized quote.");
        }
        String[] parts = token.split("\\.", -1);
        if (parts.length != 2 || parts[0].isBlank() || parts[1].isBlank()) {
            throw new IllegalArgumentException("Malformed booking quote.");
        }
        final byte[] bytes;
        final byte[] provided;
        try {
            bytes = DECODER.decode(parts[0]);
            provided = DECODER.decode(parts[1]);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException("Malformed booking quote.");
        }
        // Authenticate the exact byte string before parsing any of its contents.
        if (!MessageDigest.isEqual(hmac(bytes), provided)) {
            throw new IllegalArgumentException("Booking quote signature is invalid.");
        }
        String[] fields = new String(bytes, StandardCharsets.UTF_8).split("\\|", -1);
        if (fields.length != 14 || !VERSION.equals(fields[0])) {
            throw new IllegalArgumentException("Unsupported booking quote.");
        }
        try {
            Quote quote = new Quote(
                    UUID.fromString(fields[1]), UUID.fromString(fields[2]),
                    UUID.fromString(fields[3]), LocalDate.parse(fields[4]),
                    LocalDate.parse(fields[5]), Integer.parseInt(fields[6]),
                    Integer.parseInt(fields[7]), fields[8],
                    PublicBookingPaymentAmounts.Selection.valueOf(fields[9]),
                    new BigDecimal(fields[10]), new BigDecimal(fields[11]),
                    new BigDecimal(fields[12]), Instant.ofEpochSecond(Long.parseLong(fields[13])));
            validate(quote, false);
            if (!expectedPropertyId.equals(quote.propertyId())) {
                throw new IllegalArgumentException("Booking quote is not for this property.");
            }
            return quote;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("Booking quote is expired, invalid or inconsistent.");
        }
    }

    private void validate(Quote q, boolean issuing) {
        if (q.quoteId() == null || q.propertyId() == null || q.roomTypeId() == null
                || q.checkIn() == null || q.checkOut() == null
                || !q.checkOut().isAfter(q.checkIn()) || q.roomQuantity() < 1
                || q.roomQuantity() > 10 || q.guests() < 1 || q.guests() > 30
                || q.packageCode() == null || !q.packageCode().matches("[A-Za-z0-9_-]{1,60}")
                || q.paymentChoice() == null
                || q.expiresAt() == null
                || !q.expiresAt().isAfter(clock.instant())
                || issuing && q.expiresAt().isAfter(clock.instant().plusSeconds(MAX_LIFETIME_SECONDS))) {
            throw new IllegalArgumentException("Booking quote has invalid dates, scope or expiration.");
        }
        BigDecimal total = requireMoney(q.total());
        BigDecimal now = requireMoney(q.payableNow());
        BigDecimal later = requireMoney(q.balanceAfterCheckIn());
        if (total.signum() <= 0 || now.signum() <= 0 || now.compareTo(total) > 0
                || now.add(later).compareTo(total) != 0
                || (q.paymentChoice() == PublicBookingPaymentAmounts.Selection.FULL
                    && later.signum() != 0)
                || (q.paymentChoice() == PublicBookingPaymentAmounts.Selection.ADVANCE
                    && later.signum() <= 0)) {
            throw new IllegalArgumentException("Booking quote amount allocation is invalid.");
        }
    }

    private static BigDecimal requireMoney(BigDecimal value) {
        if (value == null || value.signum() < 0 || value.scale() > 2) {
            throw new IllegalArgumentException("Invalid INR quote amount.");
        }
        return value;
    }

    private static String money(BigDecimal value) {
        return requireMoney(value).setScale(2).toPlainString();
    }

    private byte[] hmac(byte[] payload) {
        try {
            Mac mac = Mac.getInstance(ALGORITHM);
            mac.init(new SecretKeySpec(secret, ALGORITHM));
            return mac.doFinal(payload);
        } catch (Exception ex) {
            throw new IllegalStateException("Booking quote signing unavailable.", ex);
        }
    }
}
