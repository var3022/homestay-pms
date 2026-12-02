export type FolioStatus = "OPEN" | "CLOSED" | "CANCELLED" | string;
export type PaymentMethod = "CASH" | "UPI" | "BANK_TRANSFER";

export interface FolioLineResponse {
  id: string;
  lineNumber: number;
  lineType: string;
  description: string;
  quantity: number;
  unitPrice: number | string;
  amount: number | string;
  status: string;
  serviceDate: string | null;
  createdAt: string | null;
  createdBy: string | null;
}

export interface FolioResponse {
  id: string;
  folioNumber: string;
  propertyId: string;
  reservationId: string;
  guestId: string;
  status: FolioStatus;
  currency: string;
  currentAccommodationSubtotal: number | string;
  estimatedCharges: number | string;
  postedCharges: number | string;
  postedPayments: number | string;
  postedBalance: number | string;
  lines: FolioLineResponse[];
  openedAt: string | null;
  closedAt: string | null;
  createdAt: string | null;
  createdBy: string | null;
  updatedAt: string | null;
  updatedBy: string | null;
}

export interface FolioFinancialSummaryResponse {
  folioId: string;
  folioNumber: string;
  propertyId: string;
  reservationId: string;
  guestId: string;
  currency: string;
  estimatedAccommodationCharges: number | string;
  draftIncidentals: number | string;
  postedEarnedCharges: number | string;
  advanceReceiptsTotal: number | string;
  depositApplicationsTotal: number | string;
  directArCollectionsTotal?: number | string;
  actualOutstandingReceivable: number | string;
  unappliedDepositLiability: number | string;
  hypotheticalSettlementRemaining: number | string;
  folioSubledgerReconciled: boolean;
  propertyLedgerReconciled: boolean;
  generatedAt: string | null;
}

export interface AdvanceReceiptResponse {
  id: string;
  propertyId: string;
  folioId: string;
  reservationId: string;
  guestId: string;
  receiptNumber: string;
  paymentMethod: PaymentMethod;
  amount: number | string;
  currency: string;
  status: string;
  verificationMode: string | null;
  debitAccountCode: string | null;
  creditAccountCode: string | null;
  journalEntryNumber: string | null;
  externalReference: string | null;
  verifiedAt: string | null;
  verifiedBy: string | null;
  verificationNotes: string | null;
  idempotencyKey: string | null;
  receivedAt: string | null;
  createdAt: string | null;
  createdBy: string | null;
}

export interface EarnedAccommodationChargeResponse {
  id: string;
  propertyId: string;
  folioId: string;
  reservationId: string;
  guestId: string;
  reservationRoomId: string;
  roomAssignmentId: string;
  roomId: string;
  roomNumber: string | null;
  serviceDate: string;
  chargeNumber: string;
  amount: number | string;
  currency: string;
  status: string;
  debitAccountCode: string | null;
  creditAccountCode: string | null;
  journalEntryNumber: string | null;
  idempotencyKey: string | null;
  postedAt: string | null;
  createdAt: string | null;
  createdBy: string | null;
}

export interface DepositApplicationResponse {
  id: string;
  propertyId: string;
  folioId: string;
  reservationId: string;
  guestId: string;
  advanceReceiptId: string;
  receiptNumber: string | null;
  applicationNumber: string;
  amount: number | string;
  currency: string;
  status: string;
  debitAccountCode: string | null;
  creditAccountCode: string | null;
  journalEntryNumber: string | null;
  idempotencyKey: string | null;
  appliedAt: string | null;
  createdAt: string | null;
  createdBy: string | null;
}

export interface AdvanceReceiptCreateRequest {
  amount: number;
  paymentMethod: PaymentMethod;
  externalReference?: string;
  verified?: boolean;
  verificationNotes?: string;
  paymentDate?: string;
}

export interface EarnedChargePostRequest {
  serviceDate?: string;
}

export interface DepositApplicationRequest {
  advanceReceiptId: string;
  amount: number;
}

export interface GuestArCollectionResponse {
  id: string;
  propertyId: string;
  folioId: string;
  reservationId: string;
  guestId: string;
  collectionNumber: string;
  paymentMethod: PaymentMethod;
  paymentDate: string;
  amount: number | string;
  currency: string;
  status: string;
  verificationMode: string | null;
  debitAccountCode: string | null;
  creditAccountCode: string | null;
  journalEntryNumber: string | null;
  externalReference: string | null;
  verifiedAt: string | null;
  verifiedBy: string | null;
  verificationNotes: string | null;
  idempotencyKey: string | null;
  collectedAt: string | null;
  createdAt: string | null;
  createdBy: string | null;
}

export interface GuestArCollectionCreateRequest {
  amount: number;
  paymentMethod: PaymentMethod;
  externalReference?: string;
  verified?: boolean;
  verificationNotes?: string;
  paymentDate?: string;
}

const INR_FORMATTER = new Intl.NumberFormat("en-IN", {
  style: "currency",
  currency: "INR",
  minimumFractionDigits: 2,
  maximumFractionDigits: 2,
});

export function toAmountNumber(value: number | string | null | undefined): number {
  if (value === null || value === undefined || value === "") {
    return 0;
  }
  const parsed = typeof value === "number" ? value : Number(value);
  return Number.isFinite(parsed) ? parsed : 0;
}

export function formatInr(value: number | string | null | undefined): string {
  return INR_FORMATTER.format(toAmountNumber(value));
}

export function computeReceiptRemainingMap(
  receipts: AdvanceReceiptResponse[],
  applications: DepositApplicationResponse[]
): Record<string, number> {
  const appliedByReceipt: Record<string, number> = {};
  for (const app of applications) {
    if (app.status !== "POSTED") continue;
    appliedByReceipt[app.advanceReceiptId] =
      (appliedByReceipt[app.advanceReceiptId] || 0) + toAmountNumber(app.amount);
  }

  const remaining: Record<string, number> = {};
  for (const receipt of receipts) {
    if (receipt.status !== "POSTED") {
      remaining[receipt.id] = 0;
      continue;
    }
    const rawRemaining =
      toAmountNumber(receipt.amount) - (appliedByReceipt[receipt.id] || 0);
    remaining[receipt.id] = Math.max(0, Math.round(rawRemaining * 100) / 100);
  }
  return remaining;
}

export function validateAdvanceReceiptInput(input: {
  amount: string;
  paymentMethod: PaymentMethod;
  externalReference: string;
  verified: boolean;
  verificationNotes: string;
}): string | null {
  const numericAmount = Number(input.amount);
  if (!Number.isFinite(numericAmount) || numericAmount < 0.01) {
    return "Advance receipt amount must be at least ₹0.01.";
  }

  if (
    input.paymentMethod === "UPI" ||
    input.paymentMethod === "BANK_TRANSFER"
  ) {
    if (!input.externalReference.trim()) {
      return `External transaction reference (UTR / transaction ID) is required for ${input.paymentMethod}.`;
    }
    if (!input.verified) {
      return `${input.paymentMethod} advance receipts must be manually verified against bank credit before posting.`;
    }
    if (input.verificationNotes.trim().length < 3) {
      return `Verification notes or evidence reference are required for ${input.paymentMethod}.`;
    }
  }

  return null;
}

export function computeCheckoutFinancialWarnings(
  summary: FolioFinancialSummaryResponse | null
): string[] {
  if (!summary) {
    return [];
  }

  const warnings: string[] = [];
  const ar = toAmountNumber(summary.actualOutstandingReceivable);
  const unapplied = toAmountNumber(summary.unappliedDepositLiability);
  const estimated = toAmountNumber(summary.estimatedAccommodationCharges);
  const postedEarned = toAmountNumber(summary.postedEarnedCharges);

  if (ar > 0) {
    warnings.push(
      `Outstanding Guest Receivable of ${formatInr(ar)} remains uncollected/unsettled.`
    );
  }
  if (unapplied > 0) {
    warnings.push(
      `Unapplied Guest Advance Liability of ${formatInr(unapplied)} remains on the folio.`
    );
  }
  if (estimated > 0 && postedEarned < estimated) {
    warnings.push(
      `Booked accommodation estimate (${formatInr(estimated)}) differs from posted earned revenue (${formatInr(postedEarned)}); future stay nights are unearned until completed.`
    );
  }
  if (!summary.folioSubledgerReconciled || !summary.propertyLedgerReconciled) {
    warnings.push(
      "Ledger reconciliation warning: backend reconciliation flags report an imbalance."
    );
  }

  return warnings;
}

export type PendingBillingIntentKind =
  | "receipt"
  | "earned"
  | "deposit"
  | "collection";
export type PendingBillingIntentState = "UNCERTAIN" | "EXPIRED";

export interface PendingBillingIntent {
  kind: PendingBillingIntentKind;
  idempotencyKey: string;
  state: PendingBillingIntentState;
}

/**
 * Reconciles an unresolved (uncertain or expired-key) financial posting intent
 * strictly against authoritative transaction histories using the stable Idempotency-Key.
 * Never infers success from summary balance changes alone.
 */
export function findCommittedRecordForIntent(
  intent: PendingBillingIntent,
  histories: {
    receipts: AdvanceReceiptResponse[];
    earnedCharges: EarnedAccommodationChargeResponse[];
    applications: DepositApplicationResponse[];
    collections?: GuestArCollectionResponse[];
  }
): { committed: boolean; referenceNumber: string | null } {
  if (intent.kind === "receipt") {
    const match = histories.receipts.find(
      (r) => r.idempotencyKey === intent.idempotencyKey
    );
    return match
      ? { committed: true, referenceNumber: match.receiptNumber }
      : { committed: false, referenceNumber: null };
  }
  if (intent.kind === "earned") {
    const match = histories.earnedCharges.find(
      (c) => c.idempotencyKey === intent.idempotencyKey
    );
    return match
      ? { committed: true, referenceNumber: match.chargeNumber }
      : { committed: false, referenceNumber: null };
  }
  if (intent.kind === "collection") {
    const match = (histories.collections ?? []).find(
      (c) => c.idempotencyKey === intent.idempotencyKey
    );
    return match
      ? { committed: true, referenceNumber: match.collectionNumber }
      : { committed: false, referenceNumber: null };
  }
  const match = histories.applications.find(
    (a) => a.idempotencyKey === intent.idempotencyKey
  );
  return match
    ? { committed: true, referenceNumber: match.applicationNumber }
    : { committed: false, referenceNumber: null };
}
