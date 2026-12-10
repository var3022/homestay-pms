package com.homestay.pms_backend.service;

import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.security.authorization.StaffRole;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Immutable request/review state transitions only.
 * No journal entries, payout, DB writes or public endpoint are performed here.
 */
public record GuestRefundReview(
        UUID propertyId,
        UUID folioId,
        UUID originalPaymentId,
        GuestRefundEligibility.Source source,
        BigDecimal amount,
        UUID requestedBy,
        UUID reviewedBy,
        Status status,
        String reason) {

    public enum Status { PENDING_REVIEW, APPROVED, REJECTED }

    public GuestRefundReview {
        if (propertyId == null || folioId == null || originalPaymentId == null
                || source == null || requestedBy == null || status == null) {
            throw new BusinessValidationException("Refund requires property, folio, original payment, source, requester and status");
        }
        if (reason == null || reason.isBlank() || reason.length() > 500) {
            throw new BusinessValidationException("Refund reason is required (maximum 500 characters)");
        }
        if (amount == null || amount.signum() <= 0 || amount.scale() > 2) {
            throw new BusinessValidationException("Refund requires a positive exact INR amount");
        }
        if ((status == Status.PENDING_REVIEW) != (reviewedBy == null)) {
            throw new BusinessValidationException("Only reviewed refunds may have a reviewer");
        }
        if (reviewedBy != null && requestedBy.equals(reviewedBy)) {
            throw new BusinessValidationException("The refund requester cannot review their own request");
        }
    }

    public static GuestRefundReview submit(
            UUID propertyId, UUID folioId, UUID originalPaymentId,
            GuestRefundEligibility.Source source, BigDecimal amount,
            UUID actorId, StaffRole actorRole, String reason) {
        if (!StaffOperation.GUEST_REFUND_REQUEST.isAuthorized(actorRole)) {
            throw new BusinessValidationException("This staff role cannot request refunds");
        }
        return new GuestRefundReview(propertyId, folioId, originalPaymentId,
                source, amount, actorId, null, Status.PENDING_REVIEW, reason);
    }

    private GuestRefundReview review(UUID actorId, StaffRole role, Status destination) {
        if (actorId == null || !StaffOperation.GUEST_REFUND_APPROVE.isAuthorized(role)) {
            throw new BusinessValidationException("Independent administrative review is required");
        }
        if (status != Status.PENDING_REVIEW) {
            throw new BusinessValidationException("This refund request has already been reviewed");
        }
        if (requestedBy.equals(actorId)) {
            throw new BusinessValidationException("The requester cannot approve or reject their own refund");
        }
        return new GuestRefundReview(propertyId, folioId, originalPaymentId,
                source, amount, requestedBy, actorId, destination, reason);
    }

    public GuestRefundReview approve(UUID reviewerId, StaffRole reviewerRole) {
        return review(reviewerId, reviewerRole, Status.APPROVED);
    }

    public GuestRefundReview reject(UUID reviewerId, StaffRole reviewerRole) {
        return review(reviewerId, reviewerRole, Status.REJECTED);
    }

    /**
     * Approval is NEVER proof of a completed refund or sufficient balance.
     * Callers still need authoritative locked ledger checks and payout controls.
     */
    public boolean eligibleForDisbursementReview() {
        return status == Status.APPROVED;
    }
}
