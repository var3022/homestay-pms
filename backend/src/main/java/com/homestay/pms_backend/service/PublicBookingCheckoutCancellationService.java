package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.PublicBookingHold;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.PublicBookingHoldRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Objects;
import java.util.UUID;

/**
 * Internal checkout abandonment; NOT a guest-facing or payment refund API.
 * A verified quote and its matching idempotency key are both mandatory.
 * The room-type lock is acquired before session and hold locks, matching
 * the inventory lock order used by checkout preparation/staff reservations.
 */
@Service
@ConditionalOnProperty(prefix = "public.booking", name = "holds-enabled", havingValue = "true")
public class PublicBookingCheckoutCancellationService {
    private final JdbcTemplate jdbc;
    private final RoomTypeRepository types;
    private final PublicBookingHoldRepository holds;
    private final PublicBookingQuoteSigner signer;

    public PublicBookingCheckoutCancellationService(JdbcTemplate jdbc,
            RoomTypeRepository types, PublicBookingHoldRepository holds,
            PublicBookingQuoteSigner signer) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.types = Objects.requireNonNull(types);
        this.holds = Objects.requireNonNull(holds);
        this.signer = Objects.requireNonNull(signer);
    }

    /**
     * Returns true only when an active held checkout was newly cancelled.
     * Repeated cancellation returns false; never extends or reuses the hold.
     */
    @Transactional
    public boolean cancel(UUID trustedPropertyId, String idempotencyKey,
            String signedQuote) {
        if (trustedPropertyId == null || idempotencyKey == null
                || !idempotencyKey.matches("[A-Za-z0-9_-]{16,128}")) {
            throw new IllegalArgumentException("Valid checkout scope and key required.");
        }
        var verified = signer.verify(signedQuote, trustedPropertyId);

        // The lock order is essential: room type -> session -> hold.
        var roomType = types.findByIdForUpdate(verified.roomTypeId())
                .orElseThrow(() -> new BusinessValidationException("Room type unavailable."));
        if (!trustedPropertyId.equals(roomType.getPropertyId())) {
            throw new BusinessValidationException("Checkout room type belongs to another property.");
        }
        String hash = hash(idempotencyKey);
        var rows = jdbc.query("""
                SELECT status, hold_id, signed_quote
                FROM public_booking_checkout_sessions
                WHERE property_id = ? AND request_key_hash = ?
                FOR UPDATE
                """, (rs, n) -> new CheckoutRow(
                rs.getString("status"), (UUID) rs.getObject("hold_id"),
                rs.getString("signed_quote")), trustedPropertyId, hash);
        if (rows.size() != 1) {
            throw new BusinessValidationException("Checkout session not found.");
        }
        var existing = rows.get(0);
        if (!signedQuote.equals(existing.signedQuote)) {
            throw new BusinessValidationException("Checkout quote does not match the session.");
        }
        if ("CANCELLED".equals(existing.status)) {
            return false;
        }
        if (!"HELD".equals(existing.status) || existing.holdId == null) {
            throw new BusinessValidationException("Checkout cannot be cancelled in its current state.");
        }
        var hold = holds.findByPropertyIdAndQuoteIdForUpdate(
                trustedPropertyId, verified.quoteId())
                .orElseThrow(() -> new BusinessValidationException("Checkout hold not found."));
        if (!hold.getId().equals(existing.holdId)
                || !hold.getRoomTypeId().equals(verified.roomTypeId())
                || !hold.getCheckInDate().equals(verified.checkIn())
                || !hold.getCheckOutDate().equals(verified.checkOut())
                || hold.getQuantity() != verified.roomQuantity()
                || !hold.getExpiresAt().equals(verified.expiresAt())
                || hold.getStatus() != PublicBookingHold.Status.ACTIVE) {
            throw new BusinessValidationException("Checkout hold is inconsistent or no longer active.");
        }
        hold.setStatus(PublicBookingHold.Status.RELEASED);
        holds.saveAndFlush(hold);
        int updated = jdbc.update("""
                UPDATE public_booking_checkout_sessions SET status = 'CANCELLED'
                WHERE property_id = ? AND request_key_hash = ?
                  AND status = 'HELD' AND hold_id = ?
                """, trustedPropertyId, hash, hold.getId());
        if (updated != 1) {
            throw new IllegalStateException("Checkout cancellation update failed.");
        }
        return true;
    }

    private record CheckoutRow(String status, UUID holdId, String signedQuote) {}

    private static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("Checkout key hashing unavailable.", e);
        }
    }
}
