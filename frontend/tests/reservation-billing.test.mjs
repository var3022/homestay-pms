import assert from "node:assert/strict";
import test from "node:test";
import {
  computeCheckoutFinancialWarnings,
  computeReceiptRemainingMap,
  findCommittedRecordForIntent,
  formatInr,
  validateAdvanceReceiptInput,
} from "../src/lib/billing/folio.ts";
import { GET as getReservationFolio, POST as postReservationFolio } from "../src/app/api/reservations/[id]/folio/route.ts";
import { GET as getAdvanceReceipts, POST as postAdvanceReceipt } from "../src/app/api/folios/[folioId]/advance-receipts/route.ts";
import { GET as getArCollections, POST as postArCollection } from "../src/app/api/folios/[folioId]/ar-collections/route.ts";
import {
  isIdempotencyExpired,
  isIdempotencyInProgress,
  isUncertainError,
  ApiRequestError,
} from "../src/lib/mutation-error.ts";

test("formatInr formats Indian Rupee amounts accurately using en-IN grouping", () => {
  assert.equal(formatInr(0), "₹0.00");
  assert.equal(formatInr("2500.5"), "₹2,500.50");
  assert.equal(formatInr(125000), "₹1,25,000.00");
  assert.equal(formatInr(null), "₹0.00");
});

test("computeReceiptRemainingMap handles multiple receipts and partial deposit applications", () => {
  const receipts = [
    {
      id: "rec-1",
      propertyId: "p1",
      folioId: "f1",
      reservationId: "r1",
      guestId: "g1",
      receiptNumber: "REC-001",
      paymentMethod: "CASH",
      amount: "5000.00",
      currency: "INR",
      status: "POSTED",
      verificationMode: null,
      debitAccountCode: "1000",
      creditAccountCode: "2100",
      journalEntryNumber: "JE-1",
      externalReference: null,
      verifiedAt: null,
      verifiedBy: null,
      verificationNotes: null,
      idempotencyKey: "k1",
      receivedAt: null,
      createdAt: null,
      createdBy: null,
    },
    {
      id: "rec-2",
      propertyId: "p1",
      folioId: "f1",
      reservationId: "r1",
      guestId: "g1",
      receiptNumber: "REC-002",
      paymentMethod: "UPI",
      amount: "3000.00",
      currency: "INR",
      status: "POSTED",
      verificationMode: "MANUAL_VERIFIED",
      debitAccountCode: "1010",
      creditAccountCode: "2100",
      journalEntryNumber: "JE-2",
      externalReference: "UTR-123",
      verifiedAt: null,
      verifiedBy: null,
      verificationNotes: "Bank SMS",
      idempotencyKey: "k2",
      receivedAt: null,
      createdAt: null,
      createdBy: null,
    },
  ];

  const applications = [
    {
      id: "app-1",
      propertyId: "p1",
      folioId: "f1",
      reservationId: "r1",
      guestId: "g1",
      advanceReceiptId: "rec-1",
      receiptNumber: "REC-001",
      applicationNumber: "APP-001",
      amount: "2000.00",
      currency: "INR",
      status: "POSTED",
      debitAccountCode: "2100",
      creditAccountCode: "1100",
      journalEntryNumber: "JE-3",
      idempotencyKey: "k3",
      appliedAt: null,
      createdAt: null,
      createdBy: null,
    },
  ];

  const remaining = computeReceiptRemainingMap(receipts, applications);
  assert.equal(remaining["rec-1"], 3000);
  assert.equal(remaining["rec-2"], 3000);
});

test("validateAdvanceReceiptInput enforces manual verification for UPI and BANK_TRANSFER but allows CASH", () => {
  assert.equal(
    validateAdvanceReceiptInput({
      amount: "1500",
      paymentMethod: "CASH",
      externalReference: "",
      verified: false,
      verificationNotes: "",
    }),
    null
  );

  assert.match(
    validateAdvanceReceiptInput({
      amount: "1500",
      paymentMethod: "UPI",
      externalReference: "",
      verified: true,
      verificationNotes: "Bank SMS",
    }) ?? "",
    /reference/i
  );

  assert.match(
    validateAdvanceReceiptInput({
      amount: "1500",
      paymentMethod: "BANK_TRANSFER",
      externalReference: "NEFT-99",
      verified: false,
      verificationNotes: "Statement",
    }) ?? "",
    /verified/i
  );

  assert.match(
    validateAdvanceReceiptInput({
      amount: "1500",
      paymentMethod: "UPI",
      externalReference: "UTR-99",
      verified: true,
      verificationNotes: "ok",
    }) ?? "",
    /notes/i
  );

  assert.equal(
    validateAdvanceReceiptInput({
      amount: "1500",
      paymentMethod: "UPI",
      externalReference: "UTR-99",
      verified: true,
      verificationNotes: "Verified on bank statement",
    }),
    null
  );
});

test("computeCheckoutFinancialWarnings surfaces AR, unapplied deposit, unposted revenue, and reconciliation flags", () => {
  const warnings = computeCheckoutFinancialWarnings({
    folioId: "f1",
    folioNumber: "FOL-LV-1",
    propertyId: "p1",
    reservationId: "r1",
    guestId: "g1",
    currency: "INR",
    estimatedAccommodationCharges: "10000.00",
    draftIncidentals: "0.00",
    postedEarnedCharges: "5000.00",
    advanceReceiptsTotal: "4000.00",
    depositApplicationsTotal: "1000.00",
    actualOutstandingReceivable: "4000.00",
    unappliedDepositLiability: "3000.00",
    hypotheticalSettlementRemaining: "1000.00",
    folioSubledgerReconciled: false,
    propertyLedgerReconciled: true,
    generatedAt: null,
  });

  assert.equal(warnings.length, 4);
  assert.ok(warnings.some((w) => w.includes("Outstanding Guest Receivable")));
  assert.ok(warnings.some((w) => w.includes("Unapplied Guest Advance")));
  assert.ok(warnings.some((w) => w.includes("future stay nights are unearned until completed")));
  assert.ok(warnings.some((w) => w.includes("Ledger reconciliation warning")));

  // Zero AR with unapplied advance liability must still warn
  const zeroArWithAdvance = computeCheckoutFinancialWarnings({
    folioId: "f1",
    folioNumber: "FOL-LV-1",
    propertyId: "p1",
    reservationId: "r1",
    guestId: "g1",
    currency: "INR",
    estimatedAccommodationCharges: "5000.00",
    draftIncidentals: "0.00",
    postedEarnedCharges: "5000.00",
    advanceReceiptsTotal: "5000.00",
    depositApplicationsTotal: "0.00",
    actualOutstandingReceivable: "0.00",
    unappliedDepositLiability: "5000.00",
    hypotheticalSettlementRemaining: "0.00",
    folioSubledgerReconciled: true,
    propertyLedgerReconciled: true,
    generatedAt: null,
  });
  assert.equal(zeroArWithAdvance.length, 1);
  assert.ok(zeroArWithAdvance[0].includes("Unapplied Guest Advance"));

  const cleanWarnings = computeCheckoutFinancialWarnings({
    folioId: "f1",
    folioNumber: "FOL-LV-1",
    propertyId: "p1",
    reservationId: "r1",
    guestId: "g1",
    currency: "INR",
    estimatedAccommodationCharges: "5000.00",
    draftIncidentals: "0.00",
    postedEarnedCharges: "5000.00",
    advanceReceiptsTotal: "5000.00",
    depositApplicationsTotal: "5000.00",
    actualOutstandingReceivable: "0.00",
    unappliedDepositLiability: "0.00",
    hypotheticalSettlementRemaining: "0.00",
    folioSubledgerReconciled: true,
    propertyLedgerReconciled: true,
    generatedAt: null,
  });
  assert.equal(cleanWarnings.length, 0);
});

test("idempotency error classifiers distinguish 409 in-progress, 409 expired, and 422 deterministic rejections", () => {
  const inProgress = new ApiRequestError(
    "A request with this idempotency key is currently in progress.",
    409,
    "IDEMPOTENCY_IN_PROGRESS",
    "2"
  );
  assert.equal(isIdempotencyInProgress(inProgress), true);
  assert.equal(isUncertainError(inProgress), true);

  const expired = new ApiRequestError(
    "The idempotency key has expired.",
    409,
    "IDEMPOTENCY_KEY_EXPIRED"
  );
  assert.equal(isIdempotencyExpired(expired), true);
  assert.equal(isUncertainError(expired), false);

  const taxBlocked = new ApiRequestError(
    "Earned accommodation charges cannot be posted: property tax policy is UNVERIFIED",
    400,
    "BUSINESS_VALIDATION"
  );
  assert.equal(isUncertainError(taxBlocked), false);

  const server503 = new ApiRequestError("Service Unavailable", 503);
  assert.equal(isUncertainError(server503), true);

  const networkTimeout = new Error("network timeout while posting");
  assert.equal(isUncertainError(networkTimeout), true);
});

test("findCommittedRecordForIntent reconciles strictly by idempotencyKey without inferring from balances", () => {
  const receiptMatch = findCommittedRecordForIntent(
    { kind: "receipt", idempotencyKey: "key-rec-1", state: "EXPIRED" },
    {
      receipts: [
        {
          id: "r1",
          propertyId: "p1",
          folioId: "f1",
          reservationId: "res1",
          guestId: "g1",
          receiptNumber: "REC-LV-101",
          paymentMethod: "CASH",
          amount: "2000.00",
          currency: "INR",
          status: "POSTED",
          verificationMode: null,
          debitAccountCode: "1000",
          creditAccountCode: "2100",
          journalEntryNumber: "JE-10",
          externalReference: null,
          verifiedAt: null,
          verifiedBy: null,
          verificationNotes: null,
          idempotencyKey: "key-rec-1",
          receivedAt: null,
          createdAt: null,
          createdBy: null,
        },
      ],
      earnedCharges: [],
      applications: [],
    }
  );
  assert.deepEqual(receiptMatch, {
    committed: true,
    referenceNumber: "REC-LV-101",
  });

  const unmatchedExpired = findCommittedRecordForIntent(
    { kind: "earned", idempotencyKey: "key-earned-missing", state: "EXPIRED" },
    {
      receipts: [],
      earnedCharges: [
        {
          id: "e1",
          propertyId: "p1",
          folioId: "f1",
          reservationId: "res1",
          guestId: "g1",
          reservationRoomId: "rr1",
          roomAssignmentId: "ra1",
          roomId: "rm1",
          roomNumber: "101",
          serviceDate: "2026-05-01",
          chargeNumber: "CHG-1",
          amount: "2500.00",
          currency: "INR",
          status: "POSTED",
          debitAccountCode: "1100",
          creditAccountCode: "4000",
          journalEntryNumber: "JE-11",
          idempotencyKey: "different-key",
          postedAt: null,
          createdAt: null,
          createdBy: null,
        },
      ],
      applications: [],
    }
  );
  assert.deepEqual(unmatchedExpired, {
    committed: false,
    referenceNumber: null,
  });
});

test("folio proxy routes reject invalid UUIDs with 400 and no-store cache headers", async () => {
  const req = new Request("http://localhost:3000/api/reservations/bad-id/folio");
  const r1 = await getReservationFolio(req, { params: Promise.resolve({ id: "bad-id" }) });
  assert.equal(r1.status, 400);
  assert.match(r1.headers.get("Cache-Control") ?? "", /no-store/);

  const r2 = await postReservationFolio(req, { params: Promise.resolve({ id: "bad-id" }) });
  assert.equal(r2.status, 400);

  const r3 = await getAdvanceReceipts(req, { params: Promise.resolve({ folioId: "bad-id" }) });
  assert.equal(r3.status, 400);

  const r4 = await postAdvanceReceipt(req, { params: Promise.resolve({ folioId: "bad-id" }) });
  assert.equal(r4.status, 400);
});

test("V24 AR collection proxy validation and idempotencyKey history reconciliation", async () => {
  const req = new Request("http://localhost:3000/api/folios/bad-id/ar-collections");
  const r5 = await getArCollections(req, { params: Promise.resolve({ folioId: "bad-id" }) });
  assert.equal(r5.status, 400);
  assert.match(r5.headers.get("Cache-Control") ?? "", /no-store/);

  const r6 = await postArCollection(req, { params: Promise.resolve({ folioId: "bad-id" }) });
  assert.equal(r6.status, 400);

  const colMatch = findCommittedRecordForIntent(
    { kind: "collection", idempotencyKey: "col-key-1", state: "UNCERTAIN" },
    {
      receipts: [],
      earnedCharges: [],
      applications: [],
      collections: [
        {
          id: "c1",
          propertyId: "p1",
          folioId: "f1",
          reservationId: "res1",
          guestId: "g1",
          collectionNumber: "COL-LV-10001",
          paymentMethod: "UPI",
          paymentDate: "2026-05-02",
          amount: "2500.00",
          currency: "INR",
          status: "POSTED",
          verificationMode: "MANUAL_STAFF_ATTESTATION",
          debitAccountCode: "1020",
          creditAccountCode: "1100",
          journalEntryNumber: "JE-20",
          externalReference: "UTR-20",
          verifiedAt: null,
          verifiedBy: null,
          verificationNotes: "Bank SMS",
          idempotencyKey: "col-key-1",
          collectedAt: null,
          createdAt: null,
          createdBy: null,
        },
      ],
    }
  );
  assert.deepEqual(colMatch, {
    committed: true,
    referenceNumber: "COL-LV-10001",
  });
});
