package com.homestay.pms_backend.service;

import com.homestay.pms_backend.exception.BusinessValidationException;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Pure financial bound calculation. Does not authorize, post, or execute a refund.
 * All inputs must be read under the same property/folio transactional lock.
 */
public final class GuestRefundEligibility {
    private static final BigDecimal ZERO = new BigDecimal("0.00");

    public enum Source { UNAPPLIED_ADVANCE, AR_OVERPAYMENT_CREDIT }

    private GuestRefundEligibility() {}

    private static BigDecimal money(String field, BigDecimal value) {
        if (value == null || value.signum() < 0 || value.scale() > 2) {
            throw new BusinessValidationException(field + " must be nonnegative INR with at most two decimal places");
        }
        return value.setScale(2, RoundingMode.UNNECESSARY);
    }

    public static BigDecimal remainingAdvance(
            BigDecimal postedAdvanceReceipts,
            BigDecimal depositApplications,
            BigDecimal priorPostedAdvanceRefunds) {
        BigDecimal received = money("postedAdvanceReceipts", postedAdvanceReceipts);
        BigDecimal applied = money("depositApplications", depositApplications);
        BigDecimal refunded = money("priorPostedAdvanceRefunds", priorPostedAdvanceRefunds);
        if (applied.add(refunded).compareTo(received) > 0) {
            throw new BusinessValidationException("Advance ledger totals are inconsistent; refund blocked");
        }
        return received.subtract(applied).subtract(refunded);
    }

    /**
     * An AR refund is not permitted merely because money was collected.
     * It requires an independent, previously posted credit or charge reversal,
     * verified net of earlier AR refunds.
     */
    public static BigDecimal remainingArCredit(
            BigDecimal postedArCollections,
            BigDecimal postedRefundableArCredits,
            BigDecimal priorPostedArRefunds) {
        BigDecimal collected = money("postedArCollections", postedArCollections);
        BigDecimal credit = money("postedRefundableArCredits", postedRefundableArCredits);
        BigDecimal refunded = money("priorPostedArRefunds", priorPostedArRefunds);
        if (credit.compareTo(collected) > 0 || refunded.compareTo(credit) > 0) {
            throw new BusinessValidationException("AR refund credit is not supported by posted collections and reversals");
        }
        return credit.subtract(refunded);
    }

    /**
     * Original receipt cap for source-linked advance refunds. Deposit applications
     * are already linked to advance_receipt_id in V18, so the caller must sum
     * POSTED applications and confirmed refunds for that exact receipt.
     * The folio-wide available liability remains an independent upper bound.
     * Pending payouts must be reserved separately under the same database lock.
     */
    public static BigDecimal remainingOriginalAdvanceReceipt(
            BigDecimal originalPostedReceiptAmount,
            BigDecimal postedApplicationsForReceipt,
            BigDecimal postedRefundsForReceipt,
            BigDecimal folioWideUnappliedAdvance) {
        BigDecimal received = money("originalPostedReceiptAmount", originalPostedReceiptAmount);
        BigDecimal applied = money("postedApplicationsForReceipt", postedApplicationsForReceipt);
        BigDecimal refunded = money("postedRefundsForReceipt", postedRefundsForReceipt);
        BigDecimal folioAvailable = money("folioWideUnappliedAdvance", folioWideUnappliedAdvance);
        if (applied.add(refunded).compareTo(received) > 0) {
            throw new BusinessValidationException("Original advance receipt has inconsistent applications/refunds");
        }
        return received.subtract(applied).subtract(refunded).min(folioAvailable);
    }

    /**
     * Refund of an original AR collection additionally requires a posted credit
     * derived from a lawful charge correction, not merely a paid collection.
     */
    public static BigDecimal remainingOriginalArCollection(
            BigDecimal originalPostedCollectionAmount,
            BigDecimal priorRefundsForCollection,
            BigDecimal remainingApprovedArCreditForFolio) {
        BigDecimal collected = money("originalPostedCollectionAmount", originalPostedCollectionAmount);
        BigDecimal refunded = money("priorRefundsForCollection", priorRefundsForCollection);
        BigDecimal credited = money("remainingApprovedArCreditForFolio", remainingApprovedArCreditForFolio);
        if (refunded.compareTo(collected) > 0) {
            throw new BusinessValidationException("Original AR collection refund exceeds the collected amount");
        }
        return collected.subtract(refunded).min(credited);
    }

    public static BigDecimal validateRequest(Source source, BigDecimal requested,
            BigDecimal advanceAvailable, BigDecimal arCreditAvailable) {
        if (source == null) {
            throw new BusinessValidationException("Original payment source must be specified");
        }
        BigDecimal amount = money("requested", requested);
        BigDecimal advance = money("advanceAvailable", advanceAvailable);
        BigDecimal ar = money("arCreditAvailable", arCreditAvailable);
        if (amount.compareTo(ZERO) <= 0) {
            throw new BusinessValidationException("Refund amount must be positive");
        }
        BigDecimal available = source == Source.UNAPPLIED_ADVANCE ? advance : ar;
        if (amount.compareTo(available) > 0) {
            throw new BusinessValidationException("Refund exceeds available, source-specific refundable balance");
        }
        return amount;
    }
}
