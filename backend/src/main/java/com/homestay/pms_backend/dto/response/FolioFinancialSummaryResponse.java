package com.homestay.pms_backend.dto.response;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Authoritative real-time projection of guest folio financial position
 * reconciled directly against V17 posted earned accommodation charges,
 * V16 guest advance receipts, and linked V7 double-entry general ledger lines.
 */
@Getter
@Setter
@NoArgsConstructor
public class FolioFinancialSummaryResponse {

    private UUID folioId;
    private String folioNumber;
    private UUID propertyId;
    private UUID reservationId;
    private UUID guestId;
    private String currency;

    /**
     * Estimated total accommodation charges from the reservation stay (subtotal).
     */
    private BigDecimal estimatedAccommodationCharges;

    /**
     * Total draft/scheduled incidental charges on the folio (e.g. from guest_folio_lines).
     */
    private BigDecimal draftIncidentals;

    /**
     * Authoritative sum of posted earned accommodation charges from guest_earned_accommodation_charges (status = POSTED).
     */
    private BigDecimal postedEarnedCharges;

    /**
     * Total advance receipts held as liabilities in Account 2100 (from guest_advance_receipts, status = POSTED).
     */
    private BigDecimal advanceReceiptsTotal;

    /**
     * Total deposit applications against earned charges.
     */
    private BigDecimal depositApplicationsTotal;

    /**
     * Total direct Guest AR collections posted via V24 (Dr 1010/1020, Cr 1100).
     */
    private BigDecimal directArCollectionsTotal;

    /**
     * Authoritative Guest Accounts Receivable (posted earned charges minus deposit applications).
     * Unapplied advance deposits are NEVER subtracted from this balance.
     */
    private BigDecimal actualOutstandingReceivable;

    /**
     * Alias for actualOutstandingReceivable for backward compatibility.
     */
    private BigDecimal guestAccountsReceivable;

    /**
     * Unapplied advance deposits held as liability in Account 2100 (advanceReceiptsTotal minus depositApplicationsTotal).
     */
    private BigDecimal unappliedDepositLiability;

    /**
     * Alias for unappliedDepositLiability for backward compatibility.
     */
    private BigDecimal netUnappliedDeposits;

    /**
     * Planning estimate only: projected net balance due at settlement (actualOutstandingReceivable minus unappliedDepositLiability).
     * This is NOT an authoritative ledger balance or offset; it is a planning calculation for checkout settlement.
     */
    private BigDecimal hypotheticalSettlementRemaining;

    /**
     * Alias for hypotheticalSettlementRemaining for backward compatibility.
     */
    private BigDecimal projectedSettlementBalance;

    /**
     * General ledger balance for Account 1100 (Guest AR) attributed strictly to this folio's journal entries:
     * SUM(debits) - SUM(credits).
     */
    private BigDecimal folioLedgerGuestArBalance;

    /**
     * Backward compatibility alias for folioLedgerGuestArBalance.
     */
    private BigDecimal ledgerGuestArBalance;

    /**
     * General ledger balance for Account 2100 (Advance Deposits Liability) attributed strictly to this folio's journal entries:
     * SUM(credits) - SUM(debits).
     */
    private BigDecimal folioLedgerAdvanceDepositsBalance;

    /**
     * Backward compatibility alias for folioLedgerAdvanceDepositsBalance.
     */
    private BigDecimal ledgerAdvanceDepositsBalance;

    /**
     * Property-wide general ledger balance for Account 1100 (Guest AR) across all folios/reservations:
     * SUM(debits) - SUM(credits).
     */
    private BigDecimal propertyLedgerGuestArBalance;

    /**
     * Property-wide general ledger balance for Account 2100 (Advance Deposits Liability) across all folios/reservations:
     * SUM(credits) - SUM(debits).
     */
    private BigDecimal propertyLedgerAdvanceDepositsBalance;

    /**
     * True if this specific folio's posted charges and receipts exactly match its folio-attributed
     * V7 general ledger journal lines for Account 1100 and Account 2100.
     * Note: This does NOT imply the whole property ledger reconciles.
     */
    private boolean folioSubledgerReconciled;

    /**
     * Backward compatibility alias for folioSubledgerReconciled.
     */
    private boolean ledgerReconciled;

    /**
     * True if all posted journal entries for the property in V7 are in balance (total debits == total credits).
     */
    private boolean propertyLedgerReconciled;

    /**
     * Timestamp when this authoritative projection was generated.
     */
    private Instant generatedAt;
}
