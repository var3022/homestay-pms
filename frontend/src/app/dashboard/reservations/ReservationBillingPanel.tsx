"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type {
  AdvanceReceiptResponse,
  DepositApplicationResponse,
  EarnedAccommodationChargeResponse,
  FolioFinancialSummaryResponse,
  FolioResponse,
  GuestArCollectionResponse,
  PaymentMethod,
} from "@/lib/billing/folio";
import {
  computeCheckoutFinancialWarnings,
  computeReceiptRemainingMap,
  findCommittedRecordForIntent,
  formatInr,
  toAmountNumber,
  validateAdvanceReceiptInput,
  type PendingBillingIntent,
} from "@/lib/billing/folio";
import {
  ApiRequestError,
  isIdempotencyExpired,
  isIdempotencyInProgress,
  isUncertainError,
} from "@/lib/mutation-error";

import {
  hasPostedFolioTransactions,
} from "@/lib/reservations/lifecycle";

export interface BillingFolioStateSnapshot {
  reservationId: string;
  hasFolio: boolean;
  hasFinancialTransactions: boolean;
  summary: FolioFinancialSummaryResponse | null;
}

interface ReservationSummaryProps {
  id: string;
  status: string;
  checkInDate: string;
  checkOutDate: string;
  guestName: string;
}

interface ReservationBillingPanelProps {
  reservation: ReservationSummaryProps;
  onFolioStateChange?: (state: BillingFolioStateSnapshot) => void;
}

type ActionKind = "receipt" | "earned" | "deposit" | "collection";

async function parseApiError(
  response: Response,
  fallback: string
): Promise<ApiRequestError> {
  let message = fallback;
  let code: string | undefined;
  try {
    const body = (await response.json()) as {
      message?: string;
      error?: string;
      code?: string;
    };
    message = body.message || body.error || fallback;
    code = body.code;
  } catch {
    // Keep fallback
  }
  return new ApiRequestError(
    message,
    response.status,
    code,
    response.headers.get("Retry-After")
  );
}

export function ReservationBillingPanel({
  reservation,
  onFolioStateChange,
}: ReservationBillingPanelProps) {
  const [folio, setFolio] = useState<FolioResponse | null>(null);
  const [summary, setSummary] = useState<FolioFinancialSummaryResponse | null>(
    null
  );
  const [receipts, setReceipts] = useState<AdvanceReceiptResponse[]>([]);
  const [earnedCharges, setEarnedCharges] = useState<
    EarnedAccommodationChargeResponse[]
  >([]);
  const [applications, setApplications] = useState<
    DepositApplicationResponse[]
  >([]);
  const [collections, setCollections] = useState<GuestArCollectionResponse[]>(
    []
  );

  const [loading, setLoading] = useState<boolean>(true);
  const [notFound, setNotFound] = useState<boolean>(false);
  const [forbidden, setForbidden] = useState<boolean>(false);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [refreshNonce, setRefreshNonce] = useState<number>(0);

  const [openingFolio, setOpeningFolio] = useState<boolean>(false);
  const [openFolioError, setOpenFolioError] = useState<string | null>(null);

  // Active action feedback & idempotency keys per intent
  const [activeTab, setActiveTab] = useState<
    "earned" | "receipts" | "applications" | "collections" | "lines"
  >("receipts");

  // 1. Advance Receipt form state
  const [receiptAmount, setReceiptAmount] = useState<string>("");
  const [receiptMethod, setReceiptMethod] = useState<PaymentMethod>("CASH");
  const [receiptRef, setReceiptRef] = useState<string>("");
  const [receiptVerified, setReceiptVerified] = useState<boolean>(false);
  const [receiptNotes, setReceiptNotes] = useState<string>("");
  const [receiptDate, setReceiptDate] = useState<string>("");
  const [receiptConfirming, setReceiptConfirming] = useState<boolean>(false);
  const receiptKeyRef = useRef<string>(crypto.randomUUID());

  // 2. Earned Charge form state
  const [earnedServiceDate, setEarnedServiceDate] = useState<string>("");
  const [earnedConfirming, setEarnedConfirming] = useState<boolean>(false);
  const earnedKeyRef = useRef<string>(crypto.randomUUID());

  // 3. Deposit Application form state
  const [selectedReceiptId, setSelectedReceiptId] = useState<string>("");
  const [depositAmount, setDepositAmount] = useState<string>("");
  const [depositConfirming, setDepositConfirming] = useState<boolean>(false);
  const depositKeyRef = useRef<string>(crypto.randomUUID());

  // 4. Direct AR Collection form state
  const [collectionAmount, setCollectionAmount] = useState<string>("");
  const [collectionMethod, setCollectionMethod] =
    useState<PaymentMethod>("CASH");
  const [collectionRef, setCollectionRef] = useState<string>("");
  const [collectionVerified, setCollectionVerified] = useState<boolean>(false);
  const [collectionNotes, setCollectionNotes] = useState<string>("");
  const [collectionDate, setCollectionDate] = useState<string>("");
  const [collectionConfirming, setCollectionConfirming] =
    useState<boolean>(false);
  const collectionKeyRef = useRef<string>(crypto.randomUUID());

  // Shared mutation state
  const [submittingAction, setSubmittingAction] = useState<ActionKind | null>(
    null
  );
  const [pendingIntent, setPendingIntent] =
    useState<PendingBillingIntent | null>(null);
  const pendingIntentRef = useRef<PendingBillingIntent | null>(null);
  const loadSeqRef = useRef<number>(0);
  const [actionError, setActionError] = useState<string | null>(null);
  const [actionSuccess, setActionSuccess] = useState<string | null>(null);
  const [mutationForbidden, setMutationForbidden] = useState<boolean>(false);

  const updatePendingIntent = useCallback(
    (next: PendingBillingIntent | null) => {
      pendingIntentRef.current = next;
      setPendingIntent(next);
    },
    []
  );

  const triggerRefresh = useCallback(() => {
    setLoading(true);
    setLoadError(null);
    setRefreshNonce((n) => n + 1);
  }, []);

  useEffect(() => {
    if (!onFolioStateChange) return;
    onFolioStateChange({
      reservationId: reservation.id,
      hasFolio: folio !== null,
      hasFinancialTransactions: hasPostedFolioTransactions(
        summary,
        folio !== null
      ),
      summary,
    });
  }, [reservation.id, folio, summary, onFolioStateChange]);

  // Load folio + financial summary + histories for selected reservation
  useEffect(() => {
    let active = true;
    const seq = ++loadSeqRef.current;
    async function load() {
      try {
        const folioRes = await fetch(
          `/api/reservations/${encodeURIComponent(reservation.id)}/folio`,
          { cache: "no-store" }
        );
        if (!active || seq !== loadSeqRef.current) return;

        if (folioRes.status === 404) {
          setFolio(null);
          setSummary(null);
          setReceipts([]);
          setEarnedCharges([]);
          setApplications([]);
          setNotFound(true);
          setForbidden(false);
          setLoadError(null);
          setLoading(false);
          return;
        }
        if (folioRes.status === 403) {
          setFolio(null);
          setForbidden(true);
          setNotFound(false);
          setLoadError(null);
          setLoading(false);
          return;
        }
        if (folioRes.status === 401) {
          setFolio(null);
          setLoadError("Staff session expired. Please sign in again.");
          setLoading(false);
          return;
        }
        if (!folioRes.ok) {
          const err = await parseApiError(
            folioRes,
            "Unable to load reservation folio."
          );
          if (active) {
            setLoadError(err.message);
            setLoading(false);
          }
          return;
        }

        const folioData = (await folioRes.json()) as FolioResponse;
        if (!active) return;

        const [summaryRes, receiptsRes, earnedRes, appsRes, collectionsRes] =
          await Promise.all([
            fetch(
              `/api/folios/${encodeURIComponent(folioData.id)}/financial-summary`,
              { cache: "no-store" }
            ),
            fetch(
              `/api/folios/${encodeURIComponent(folioData.id)}/advance-receipts`,
              { cache: "no-store" }
            ),
            fetch(
              `/api/folios/${encodeURIComponent(folioData.id)}/earned-charges`,
              { cache: "no-store" }
            ),
            fetch(
              `/api/folios/${encodeURIComponent(folioData.id)}/deposit-applications`,
              { cache: "no-store" }
            ),
            fetch(
              `/api/folios/${encodeURIComponent(folioData.id)}/ar-collections`,
              { cache: "no-store" }
            ),
          ]);

        if (!active) return;

        if (!summaryRes.ok) {
          const err = await parseApiError(
            summaryRes,
            "Unable to load folio financial summary."
          );
          setLoadError(err.message);
          setLoading(false);
          return;
        }

        const summaryData =
          (await summaryRes.json()) as FolioFinancialSummaryResponse;
        const receiptsData = receiptsRes.ok
          ? ((await receiptsRes.json()) as AdvanceReceiptResponse[])
          : [];
        const earnedData = earnedRes.ok
          ? ((await earnedRes.json()) as EarnedAccommodationChargeResponse[])
          : [];
        const appsData = appsRes.ok
          ? ((await appsRes.json()) as DepositApplicationResponse[])
          : [];
        const collectionsData = collectionsRes.ok
          ? ((await collectionsRes.json()) as GuestArCollectionResponse[])
          : [];

        if (!active || seq !== loadSeqRef.current) return;
        setFolio(folioData);
        setSummary(summaryData);
        setReceipts(receiptsData);
        setEarnedCharges(earnedData);
        setApplications(appsData);
        setCollections(collectionsData);
        setNotFound(false);
        setForbidden(false);
        setLoadError(null);
        setLoading(false);

        const currentPending = pendingIntentRef.current;
        if (currentPending) {
          const reconciliation = findCommittedRecordForIntent(currentPending, {
            receipts: receiptsData,
            earnedCharges: earnedData,
            applications: appsData,
            collections: collectionsData,
          });
          if (reconciliation.committed) {
            if (currentPending.kind === "receipt") {
              receiptKeyRef.current = crypto.randomUUID();
              setReceiptConfirming(false);
              setReceiptAmount("");
              setReceiptRef("");
              setReceiptVerified(false);
              setReceiptNotes("");
              setReceiptDate("");
            } else if (currentPending.kind === "earned") {
              earnedKeyRef.current = crypto.randomUUID();
              setEarnedConfirming(false);
              setEarnedServiceDate("");
            } else if (currentPending.kind === "deposit") {
              depositKeyRef.current = crypto.randomUUID();
              setDepositConfirming(false);
              setDepositAmount("");
            } else if (currentPending.kind === "collection") {
              collectionKeyRef.current = crypto.randomUUID();
              setCollectionConfirming(false);
              setCollectionAmount("");
              setCollectionRef("");
              setCollectionVerified(false);
              setCollectionNotes("");
              setCollectionDate("");
            }
            updatePendingIntent(null);
            setActionError(null);
            setActionSuccess(
              `Verified in ledger history: ${
                reconciliation.referenceNumber ?? "Transaction"
              } already committed.`
            );
          }
        }
      } catch {
        if (active && seq === loadSeqRef.current) {
          setLoadError("Network error while loading guest billing details.");
          setLoading(false);
        }
      }
    }
    void load();
    return () => {
      active = false;
    };
  }, [reservation.id, refreshNonce, updatePendingIntent]);

  const remainingByReceipt = useMemo(
    () => computeReceiptRemainingMap(receipts, applications),
    [receipts, applications]
  );

  const eligibleReceiptsForApplication = useMemo(
    () =>
      receipts.filter(
        (r) => r.status === "POSTED" && (remainingByReceipt[r.id] || 0) > 0
      ),
    [receipts, remainingByReceipt]
  );

  const checkoutWarnings = useMemo(
    () => computeCheckoutFinancialWarnings(summary),
    [summary]
  );

  const handleOpenFolio = async () => {
    if (openingFolio) return;
    setOpeningFolio(true);
    setOpenFolioError(null);
    try {
      const res = await fetch(
        `/api/reservations/${encodeURIComponent(reservation.id)}/folio`,
        { method: "POST" }
      );
      if (!res.ok) {
        const err = await parseApiError(res, "Unable to open operational folio.");
        setOpenFolioError(err.message);
        return;
      }
      triggerRefresh();
    } catch {
      setOpenFolioError("Network error while opening operational folio.");
    } finally {
      setOpeningFolio(false);
    }
  };

  const handleMutationError = (kind: ActionKind, err: unknown) => {
    const activeKey =
      kind === "receipt"
        ? receiptKeyRef.current
        : kind === "earned"
          ? earnedKeyRef.current
          : kind === "deposit"
            ? depositKeyRef.current
            : collectionKeyRef.current;

    if (err instanceof ApiRequestError && err.status === 403) {
      setMutationForbidden(true);
      setActionError("Permission denied: your role has read-only billing access.");
      return;
    }

    if (isIdempotencyInProgress(err)) {
      updatePendingIntent({
        kind,
        idempotencyKey: activeKey,
        state: "UNCERTAIN",
      });
      setActionError(
        "This financial posting is currently in progress. Refreshing authoritative transaction histories before any retry."
      );
      triggerRefresh();
      return;
    }

    if (isIdempotencyExpired(err)) {
      updatePendingIntent({
        kind,
        idempotencyKey: activeKey,
        state: "EXPIRED",
      });
      setActionError(
        "Manual reconciliation required: the idempotency key expired. Refreshing ledger history to check whether the original posting committed; the intent remains locked."
      );
      triggerRefresh();
      return;
    }

    if (isUncertainError(err)) {
      updatePendingIntent({
        kind,
        idempotencyKey: activeKey,
        state: "UNCERTAIN",
      });
      setActionError(
        "Uncertain network/server outcome. Refreshing authoritative transaction histories; verify ledger records or retry with the same preserved key."
      );
      triggerRefresh();
      return;
    }

    // Definite rejection (400 / 422 / etc.) -> allow editing with a fresh intent key
    if (kind === "receipt") receiptKeyRef.current = crypto.randomUUID();
    if (kind === "earned") earnedKeyRef.current = crypto.randomUUID();
    if (kind === "deposit") depositKeyRef.current = crypto.randomUUID();
    if (kind === "collection") collectionKeyRef.current = crypto.randomUUID();
    updatePendingIntent(null);
    setActionError(
      err instanceof Error ? err.message : "Financial posting failed."
    );
  };

  const handleSubmitAdvanceReceipt = async () => {
    if (!folio || submittingAction) return;
    const validationError = validateAdvanceReceiptInput({
      amount: receiptAmount,
      paymentMethod: receiptMethod,
      externalReference: receiptRef,
      verified: receiptVerified,
      verificationNotes: receiptNotes,
    });
    if (validationError) {
      setActionError(validationError);
      return;
    }

    setSubmittingAction("receipt");
    setActionError(null);
    setActionSuccess(null);

    try {
      const payload = {
        amount: Number(receiptAmount),
        paymentMethod: receiptMethod,
        ...(receiptRef.trim() ? { externalReference: receiptRef.trim() } : {}),
        ...(receiptMethod === "UPI" || receiptMethod === "BANK_TRANSFER"
          ? {
              verified: receiptVerified,
              verificationNotes: receiptNotes.trim(),
            }
          : {}),
        ...(receiptDate ? { paymentDate: receiptDate } : {}),
      };

      const res = await fetch(
        `/api/folios/${encodeURIComponent(folio.id)}/advance-receipts`,
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "Idempotency-Key": receiptKeyRef.current,
          },
          body: JSON.stringify(payload),
        }
      );

      if (!res.ok) {
        throw await parseApiError(res, "Failed to record advance receipt.");
      }

      const data = (await res.json()) as AdvanceReceiptResponse;
      const replayed = res.headers.get("Idempotent-Replayed") === "true";

      receiptKeyRef.current = crypto.randomUUID();
      updatePendingIntent(null);
      setReceiptConfirming(false);
      setReceiptAmount("");
      setReceiptRef("");
      setReceiptVerified(false);
      setReceiptNotes("");
      setReceiptDate("");
      setActionSuccess(
        replayed
          ? `Idempotent replay: Advance receipt ${data.receiptNumber} (${formatInr(
              data.amount
            )}) already recorded.`
          : `Recorded advance receipt ${data.receiptNumber} (${formatInr(
              data.amount
            )}) into Account 2100.`
      );
      triggerRefresh();
    } catch (err) {
      handleMutationError("receipt", err);
    } finally {
      setSubmittingAction(null);
    }
  };

  const handleSubmitEarnedCharges = async () => {
    if (!folio || submittingAction) return;
    setSubmittingAction("earned");
    setActionError(null);
    setActionSuccess(null);

    try {
      const payload = earnedServiceDate
        ? { serviceDate: earnedServiceDate }
        : {};
      const res = await fetch(
        `/api/folios/${encodeURIComponent(folio.id)}/earned-charges`,
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "Idempotency-Key": earnedKeyRef.current,
          },
          body: JSON.stringify(payload),
        }
      );

      if (!res.ok) {
        throw await parseApiError(res, "Failed to post earned room charges.");
      }

      const data = (await res.json()) as EarnedAccommodationChargeResponse[];
      const replayed = res.headers.get("Idempotent-Replayed") === "true";

      earnedKeyRef.current = crypto.randomUUID();
      updatePendingIntent(null);
      setEarnedConfirming(false);
      setEarnedServiceDate("");
      setActionSuccess(
        replayed
          ? `Idempotent replay: ${data.length} earned charge(s) already posted.`
          : `Posted ${data.length} earned accommodation charge(s) to Guest AR (1100) / Room Revenue (4000).`
      );
      triggerRefresh();
    } catch (err) {
      handleMutationError("earned", err);
    } finally {
      setSubmittingAction(null);
    }
  };

  const handleSubmitDepositApplication = async () => {
    if (!folio || submittingAction) return;
    const numericAmount = Number(depositAmount);
    if (!selectedReceiptId) {
      setActionError("Select a posted advance receipt to apply.");
      return;
    }
    if (!Number.isFinite(numericAmount) || numericAmount < 0.01) {
      setActionError("Application amount must be at least ₹0.01.");
      return;
    }

    setSubmittingAction("deposit");
    setActionError(null);
    setActionSuccess(null);

    try {
      const res = await fetch(
        `/api/folios/${encodeURIComponent(folio.id)}/deposit-applications`,
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "Idempotency-Key": depositKeyRef.current,
          },
          body: JSON.stringify({
            advanceReceiptId: selectedReceiptId,
            amount: numericAmount,
          }),
        }
      );

      if (!res.ok) {
        throw await parseApiError(res, "Failed to apply advance deposit.");
      }

      const data = (await res.json()) as DepositApplicationResponse;
      const replayed = res.headers.get("Idempotent-Replayed") === "true";

      depositKeyRef.current = crypto.randomUUID();
      updatePendingIntent(null);
      setDepositConfirming(false);
      setDepositAmount("");
      setActionSuccess(
        replayed
          ? `Idempotent replay: Deposit application ${data.applicationNumber} (${formatInr(
              data.amount
            )}) already posted.`
          : `Applied ${formatInr(
              data.amount
            )} from receipt ${data.receiptNumber ?? ""} (Dr 2100 / Cr 1100).`
      );
      triggerRefresh();
    } catch (err) {
      handleMutationError("deposit", err);
    } finally {
      setSubmittingAction(null);
    }
  };

  const handleSubmitArCollection = async () => {
    if (!folio || submittingAction) return;
    const validationError = validateAdvanceReceiptInput({
      amount: collectionAmount,
      paymentMethod: collectionMethod,
      externalReference: collectionRef,
      verified: collectionVerified,
      verificationNotes: collectionNotes,
    });
    if (validationError) {
      setActionError(validationError);
      return;
    }

    setSubmittingAction("collection");
    setActionError(null);
    setActionSuccess(null);

    try {
      const payload = {
        amount: Number(collectionAmount),
        paymentMethod: collectionMethod,
        ...(collectionRef.trim()
          ? { externalReference: collectionRef.trim() }
          : {}),
        ...(collectionMethod === "UPI" || collectionMethod === "BANK_TRANSFER"
          ? {
              verified: collectionVerified,
              verificationNotes: collectionNotes.trim(),
            }
          : {}),
        ...(collectionDate ? { paymentDate: collectionDate } : {}),
      };

      const res = await fetch(
        `/api/folios/${encodeURIComponent(folio.id)}/ar-collections`,
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "Idempotency-Key": collectionKeyRef.current,
          },
          body: JSON.stringify(payload),
        }
      );

      if (!res.ok) {
        throw await parseApiError(res, "Failed to collect posted Guest AR.");
      }

      const data = (await res.json()) as GuestArCollectionResponse;
      const replayed = res.headers.get("Idempotent-Replayed") === "true";

      collectionKeyRef.current = crypto.randomUUID();
      updatePendingIntent(null);
      setCollectionConfirming(false);
      setCollectionAmount("");
      setCollectionRef("");
      setCollectionVerified(false);
      setCollectionNotes("");
      setCollectionDate("");
      setActionSuccess(
        replayed
          ? `Idempotent replay: AR collection ${data.collectionNumber} (${formatInr(
              data.amount
            )}) already posted.`
          : `Collected ${formatInr(
              data.amount
            )} against posted Guest AR (${data.collectionNumber}, Dr ${data.debitAccountCode ?? "1010/1020"} / Cr 1100).`
      );
      triggerRefresh();
    } catch (err) {
      handleMutationError("collection", err);
    } finally {
      setSubmittingAction(null);
    }
  };

  const isFolioOpen = folio?.status === "OPEN";
  const canAttemptMutations = isFolioOpen && !mutationForbidden;

  return (
    <section
      aria-label="Guest Billing and Folio"
      className="rounded-xl border border-[#dfe5dc] bg-[#fafbf9] p-4 sm:p-5 space-y-5"
    >
      {/* A. Header & Reservation Identity */}
      <div className="flex flex-wrap items-start justify-between gap-3 border-b border-[#e5e9e2] pb-3">
        <div>
          <h3 className="text-sm font-semibold text-[#294638]">
            Guest Billing &amp; Folio
          </h3>
          <p className="mt-0.5 text-xs text-[#647269]">
            {reservation.guestName} · Stay {reservation.checkInDate} to{" "}
            {reservation.checkOutDate} · Status:{" "}
            <span className="font-medium text-[#24382e]">
              {reservation.status}
            </span>
          </p>
        </div>

        <div className="flex items-center gap-2">
          {folio && (
            <span className="rounded-full border border-[#cfd8cd] bg-white px-2.5 py-0.5 text-xs font-medium text-[#294638]">
              {folio.folioNumber} · {folio.status}
            </span>
          )}
          <button
            type="button"
            onClick={triggerRefresh}
            disabled={loading}
            className="rounded-lg border border-[#d6ddd4] bg-white px-2.5 py-1 text-xs font-medium text-[#294638] hover:bg-[#f0f4ef] disabled:opacity-50"
          >
            Refresh
          </button>
        </div>
      </div>

      {/* Loading State */}
      {loading && (
        <p className="text-xs text-[#647269]">Loading folio and ledger summary...</p>
      )}

      {/* 403 Forbidden */}
      {!loading && forbidden && (
        <div className="rounded-lg border border-[#e7d6c3] bg-[#fdf8f1] p-3 text-xs text-[#7c5319]">
          Your staff role does not have permission to view guest billing details
          for this reservation.
        </div>
      )}

      {/* Generic Error */}
      {!loading && loadError && (
        <div className="rounded-lg border border-[#e6c6c6] bg-[#fdf4f4] p-3 text-xs text-[#8a2626] flex items-center justify-between gap-2">
          <span>{loadError}</span>
          <button
            type="button"
            onClick={triggerRefresh}
            className="rounded border border-[#d9a8a8] bg-white px-2.5 py-1 text-xs font-medium text-[#8a2626] hover:bg-[#faf0f0]"
          >
            Retry
          </button>
        </div>
      )}

      {/* B. No Folio Exists Yet (404) */}
      {!loading && notFound && !forbidden && !loadError && (
        <div className="rounded-lg border border-[#e2e6de] bg-white p-4 space-y-3">
          <p className="text-xs text-[#546259]">
            No operational folio was found for this reservation (either none has
            been opened yet, or the resource is outside your property scope).
          </p>
          {openFolioError && (
            <p className="text-xs text-[#8a2626]">{openFolioError}</p>
          )}
          {reservation.status !== "CANCELLED" ? (
            <button
              type="button"
              onClick={handleOpenFolio}
              disabled={openingFolio}
              className="rounded-lg bg-[#294638] px-3.5 py-2 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
            >
              {openingFolio ? "Opening Folio..." : "Open Operational Folio"}
            </button>
          ) : (
            <p className="text-[11px] text-[#7a877e]">
              Folios cannot be opened for cancelled reservations.
            </p>
          )}
        </div>
      )}

      {/* Loaded Folio Content */}
      {!loading && folio && summary && (
        <>
          {/* Reconciliation Warning Banner */}
          {(!summary.folioSubledgerReconciled ||
            !summary.propertyLedgerReconciled) && (
            <div className="rounded-lg border border-[#e5c27b] bg-[#fff8e7] p-3 text-xs text-[#734a08]">
              <strong>Ledger Reconciliation Warning:</strong>{" "}
              {!summary.folioSubledgerReconciled &&
                "Folio subledger does not match V7 general ledger lines. "}
              {!summary.propertyLedgerReconciled &&
                "Property-wide V7 ledger entries report an imbalance."}
            </div>
          )}

          {/* C. Authoritative Financial Summary Cards */}
          <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
            <div className="rounded-lg border border-[#e2e6de] bg-white p-3">
              <p className="text-[11px] font-medium text-[#647269]">
                Booked Accommodation Estimate
              </p>
              <p className="mt-1 text-base font-semibold text-[#1f2b24]">
                {formatInr(summary.estimatedAccommodationCharges)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#7a877e]">
                Not yet earned revenue
              </p>
            </div>

            <div className="rounded-lg border border-[#e2e6de] bg-white p-3">
              <p className="text-[11px] font-medium text-[#647269]">
                Posted Accommodation Revenue
              </p>
              <p className="mt-1 text-base font-semibold text-[#294638]">
                {formatInr(summary.postedEarnedCharges)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#7a877e]">
                Earned and posted to the ledger
              </p>
            </div>

            <div className="rounded-lg border border-[#e2e6de] bg-white p-3">
              <p className="text-[11px] font-medium text-[#647269]">
                Advance Receipts
              </p>
              <p className="mt-1 text-base font-semibold text-[#1f2b24]">
                {formatInr(summary.advanceReceiptsTotal)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#7a877e]">
                Money received and recognized as an advance liability
              </p>
            </div>

            <div className="rounded-lg border border-[#e2e6de] bg-white p-3">
              <p className="text-[11px] font-medium text-[#647269]">
                Applied Advances
              </p>
              <p className="mt-1 text-base font-semibold text-[#1f2b24]">
                {formatInr(summary.depositApplicationsTotal)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#7a877e]">
                Advance balances applied against Guest AR
              </p>
            </div>

            <div className="rounded-lg border border-[#e2e6de] bg-white p-3">
              <p className="text-[11px] font-medium text-[#647269]">
                Direct AR Collections
              </p>
              <p className="mt-1 text-base font-semibold text-[#294638]">
                {formatInr(summary.directArCollectionsTotal ?? 0)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#7a877e]">
                Cash/bank collected against posted Guest AR
              </p>
            </div>

            <div className="rounded-lg border border-[#e2e6de] bg-white p-3">
              <p className="text-[11px] font-medium text-[#647269]">
                Outstanding Guest Receivable
              </p>
              <p
                className={`mt-1 text-base font-semibold ${
                  toAmountNumber(summary.actualOutstandingReceivable) > 0
                    ? "text-[#9a4d13]"
                    : "text-[#1f2b24]"
                }`}
              >
                {formatInr(summary.actualOutstandingReceivable)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#7a877e]">
                Posted earned charges not yet settled
              </p>
            </div>

            <div className="rounded-lg border border-[#e2e6de] bg-white p-3">
              <p className="text-[11px] font-medium text-[#647269]">
                Unapplied Guest Advance
              </p>
              <p className="mt-1 text-base font-semibold text-[#1f2b24]">
                {formatInr(summary.unappliedDepositLiability)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#7a877e]">
                Existing advance liability not yet applied
              </p>
            </div>

            <div className="rounded-lg border border-[#e2e6de] bg-white p-3">
              <p className="text-[11px] font-medium text-[#647269]">
                Draft Incidentals
              </p>
              <p className="mt-1 text-base font-semibold text-[#1f2b24]">
                {formatInr(summary.draftIncidentals)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#7a877e]">
                Scheduled/draft folio lines
              </p>
            </div>

            <div className="rounded-lg border border-[#e2e6de] bg-[#f4f7f3] p-3">
              <p className="text-[11px] font-medium text-[#4a5c51]">
                Planning Settlement Estimate
              </p>
              <p className="mt-1 text-base font-semibold text-[#1f2b24]">
                {formatInr(summary.hypotheticalSettlementRemaining)}
              </p>
              <p className="mt-0.5 text-[10px] text-[#6a786f]">
                Informational only, not an authoritative ledger balance
              </p>
            </div>
          </div>

          {/* F. Operational Checkout Separation & Readiness Notice */}
          <div className="rounded-lg border border-[#dce3d9] bg-white p-3.5 space-y-2">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <span className="text-xs font-semibold text-[#294638]">
                Checkout Financial Readiness (Non-blocking)
              </span>
              <span className="text-[11px] text-[#647269]">
                Operational checkout is separate from financial settlement
              </span>
            </div>
            {checkoutWarnings.length === 0 ? (
              <p className="text-xs text-[#2e5a40]">
                No outstanding Guest AR, unapplied advances, or unposted
                accommodation estimates detected in this summary. Note: no final
                tax invoice has been issued by V15–V18.
              </p>
            ) : (
              <ul className="list-disc space-y-1 pl-4 text-xs text-[#855212]">
                {checkoutWarnings.map((warning) => (
                  <li key={warning}>{warning}</li>
                ))}
              </ul>
            )}
          </div>

          {/* Action Feedback */}
          {actionError && (
            <div className="rounded-lg border border-[#e6c6c6] bg-[#fdf4f4] p-3 text-xs text-[#8a2626]">
              {actionError}
            </div>
          )}
          {actionSuccess && (
            <div className="rounded-lg border border-[#bfd9c9] bg-[#eef7f1] p-3 text-xs text-[#1f5137]">
              {actionSuccess}
            </div>
          )}

          {/* E. Authorized Operational Actions */}
          {canAttemptMutations && (
            <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
              {/* 1. Record Advance Receipt */}
              <div className="rounded-lg border border-[#e2e6de] bg-white p-3.5 space-y-2.5">
                <div>
                  <h4 className="text-xs font-semibold text-[#294638]">
                    Record Advance Receipt
                  </h4>
                  <p className="text-[11px] text-[#647269]">
                    Credits Account 2100 (Advance Liability). Not a final AR
                    settlement.
                  </p>
                </div>

                <div className="space-y-2">
                  <input
                    type="number"
                    min="0.01"
                    step="0.01"
                    placeholder="Amount (INR)"
                    value={receiptAmount}
                    onChange={(e) => {
                      setReceiptAmount(e.target.value);
                      setReceiptConfirming(false);
                    }}
                    disabled={submittingAction !== null}
                    className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                  />
                  <select
                    value={receiptMethod}
                    onChange={(e) => {
                      setReceiptMethod(e.target.value as PaymentMethod);
                      setReceiptConfirming(false);
                    }}
                    disabled={submittingAction !== null}
                    aria-label="Advance payment method"
                    className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                  >
                    <option value="CASH">CASH</option>
                    <option value="UPI">UPI</option>
                    <option value="BANK_TRANSFER">BANK_TRANSFER</option>
                  </select>
                  <input
                    type="date"
                    value={receiptDate}
                    onChange={(e) => setReceiptDate(e.target.value)}
                    disabled={submittingAction !== null}
                    aria-label="Payment date"
                    className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                  />

                  {(receiptMethod === "UPI" ||
                    receiptMethod === "BANK_TRANSFER") && (
                    <div className="space-y-2 rounded bg-[#f8faf7] p-2.5 border border-[#e3e8e0]">
                      <p className="text-[10px] text-[#59675e]">
                        Manual verification against bank credit (not automated
                        bank reconciliation).
                      </p>
                      <input
                        type="text"
                        placeholder="UTR / Transaction Reference *"
                        value={receiptRef}
                        onChange={(e) => setReceiptRef(e.target.value)}
                        className="w-full rounded border border-[#d6ddd4] bg-white px-2 py-1 text-xs"
                      />
                      <input
                        type="text"
                        placeholder="Verification notes (e.g. bank SMS / statement) *"
                        value={receiptNotes}
                        onChange={(e) => setReceiptNotes(e.target.value)}
                        className="w-full rounded border border-[#d6ddd4] bg-white px-2 py-1 text-xs"
                      />
                      <label className="flex items-center gap-1.5 text-[11px] text-[#24382e]">
                        <input
                          type="checkbox"
                          checked={receiptVerified}
                          onChange={(e) => setReceiptVerified(e.target.checked)}
                        />
                        <span>Verified against bank credit</span>
                      </label>
                    </div>
                  )}

                  {pendingIntent?.kind === "receipt" ? (
                    <div className="space-y-1.5">
                      {pendingIntent.state === "EXPIRED" ? (
                        <p className="rounded bg-[#fff8e7] p-2 text-[11px] text-[#734a08]">
                          Intent locked: idempotency key expired without confirmed
                          match in ledger history.
                        </p>
                      ) : (
                        <button
                          type="button"
                          onClick={handleSubmitAdvanceReceipt}
                          disabled={submittingAction !== null}
                          className="w-full rounded bg-[#855212] px-3 py-1.5 text-xs font-semibold text-white hover:bg-[#6f440e] disabled:opacity-50"
                        >
                          Retry with Same Key
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={triggerRefresh}
                        disabled={loading}
                        className="w-full rounded border border-[#d6ddd4] px-3 py-1 text-[11px] text-[#4c5b52]"
                      >
                        Re-check Ledger History
                      </button>
                    </div>
                  ) : !receiptConfirming ? (
                    <button
                      type="button"
                      onClick={() => {
                        setActionError(null);
                        setReceiptConfirming(true);
                      }}
                      disabled={submittingAction !== null}
                      className="w-full rounded bg-[#294638] px-3 py-1.5 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
                    >
                      Review Advance Receipt
                    </button>
                  ) : (
                    <div className="flex gap-2">
                      <button
                        type="button"
                        onClick={handleSubmitAdvanceReceipt}
                        disabled={submittingAction !== null}
                        className="flex-1 rounded bg-[#294638] px-2.5 py-1.5 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
                      >
                        {submittingAction === "receipt"
                          ? "Posting..."
                          : "Confirm & Post"}
                      </button>
                      <button
                        type="button"
                        onClick={() => setReceiptConfirming(false)}
                        className="rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs text-[#4c5b52]"
                      >
                        Cancel
                      </button>
                    </div>
                  )}
                </div>
              </div>

              {/* 2. Post Earned Accommodation Charges */}
              <div className="rounded-lg border border-[#e2e6de] bg-white p-3.5 space-y-2.5">
                <div>
                  <h4 className="text-xs font-semibold text-[#294638]">
                    Post Earned Room Charges
                  </h4>
                  <p className="text-[11px] text-[#647269]">
                    Backend determines eligible completed room-nights (up to
                    propertyToday - 1) and enforces V17 tax-policy &amp; period
                    guards.
                  </p>
                </div>

                <input
                  type="date"
                  value={earnedServiceDate}
                  onChange={(e) => {
                    setEarnedServiceDate(e.target.value);
                    setEarnedConfirming(false);
                  }}
                  aria-label="Optional service date"
                  disabled={submittingAction !== null}
                  className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                />
                <p className="text-[10px] text-[#7a877e]">
                  Leave date blank to post all eligible completed unposted
                  nights.
                </p>

                {pendingIntent?.kind === "earned" ? (
                  <div className="space-y-1.5">
                    {pendingIntent.state === "EXPIRED" ? (
                      <p className="rounded bg-[#fff8e7] p-2 text-[11px] text-[#734a08]">
                        Intent locked: idempotency key expired without confirmed
                        match in ledger history.
                      </p>
                    ) : (
                      <button
                        type="button"
                        onClick={handleSubmitEarnedCharges}
                        disabled={submittingAction !== null}
                        className="w-full rounded bg-[#855212] px-3 py-1.5 text-xs font-semibold text-white"
                      >
                        Retry with Same Key
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={triggerRefresh}
                      disabled={loading}
                      className="w-full rounded border border-[#d6ddd4] px-3 py-1 text-[11px] text-[#4c5b52]"
                    >
                      Re-check Ledger History
                    </button>
                  </div>
                ) : !earnedConfirming ? (
                  <button
                    type="button"
                    onClick={() => {
                      setActionError(null);
                      setEarnedConfirming(true);
                    }}
                    disabled={submittingAction !== null}
                    className="w-full rounded bg-[#294638] px-3 py-1.5 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
                  >
                    Post Earned Revenue
                  </button>
                ) : (
                  <div className="space-y-2">
                    <p className="text-[11px] font-medium text-[#294638]">
                      Confirm recognizing earned accommodation revenue (Dr 1100
                      Guest AR / Cr 4000 Room Revenue)?
                    </p>
                    <div className="flex gap-2">
                      <button
                        type="button"
                        onClick={handleSubmitEarnedCharges}
                        disabled={submittingAction !== null}
                        className="flex-1 rounded bg-[#294638] px-2.5 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
                      >
                        {submittingAction === "earned"
                          ? "Posting..."
                          : "Confirm Post"}
                      </button>
                      <button
                        type="button"
                        onClick={() => setEarnedConfirming(false)}
                        className="rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs text-[#4c5b52]"
                      >
                        Cancel
                      </button>
                    </div>
                  </div>
                )}
              </div>

              {/* 3. Apply Advance Against Receivable */}
              <div className="rounded-lg border border-[#e2e6de] bg-white p-3.5 space-y-2.5">
                <div>
                  <h4 className="text-xs font-semibold text-[#294638]">
                    Apply Advance to Guest AR
                  </h4>
                  <p className="text-[11px] text-[#647269]">
                    Dr 2100 Advance Liability / Cr 1100 Guest AR. Does not
                    collect additional money.
                  </p>
                </div>

                <select
                  value={selectedReceiptId}
                  onChange={(e) => {
                    setSelectedReceiptId(e.target.value);
                    setDepositConfirming(false);
                  }}
                  aria-label="Select advance receipt"
                  disabled={
                    submittingAction !== null ||
                    eligibleReceiptsForApplication.length === 0
                  }
                  className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                >
                  <option value="">
                    {eligibleReceiptsForApplication.length === 0
                      ? "No unapplied receipts"
                      : "Select advance receipt..."}
                  </option>
                  {eligibleReceiptsForApplication.map((r) => (
                    <option key={r.id} value={r.id}>
                      {r.receiptNumber} · Remaining{" "}
                      {formatInr(remainingByReceipt[r.id] || 0)}
                    </option>
                  ))}
                </select>

                <input
                  type="number"
                  min="0.01"
                  step="0.01"
                  placeholder="Amount to apply (INR)"
                  value={depositAmount}
                  onChange={(e) => {
                    setDepositAmount(e.target.value);
                    setDepositConfirming(false);
                  }}
                  disabled={
                    submittingAction !== null ||
                    eligibleReceiptsForApplication.length === 0
                  }
                  className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                />

                {pendingIntent?.kind === "deposit" ? (
                  <div className="space-y-1.5">
                    {pendingIntent.state === "EXPIRED" ? (
                      <p className="rounded bg-[#fff8e7] p-2 text-[11px] text-[#734a08]">
                        Intent locked: idempotency key expired without confirmed
                        match in ledger history.
                      </p>
                    ) : (
                      <button
                        type="button"
                        onClick={handleSubmitDepositApplication}
                        disabled={submittingAction !== null}
                        className="w-full rounded bg-[#855212] px-3 py-1.5 text-xs font-semibold text-white"
                      >
                        Retry with Same Key
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={triggerRefresh}
                      disabled={loading}
                      className="w-full rounded border border-[#d6ddd4] px-3 py-1 text-[11px] text-[#4c5b52]"
                    >
                      Re-check Ledger History
                    </button>
                  </div>
                ) : !depositConfirming ? (
                  <button
                    type="button"
                    onClick={() => {
                      setActionError(null);
                      setDepositConfirming(true);
                    }}
                    disabled={
                      submittingAction !== null ||
                      eligibleReceiptsForApplication.length === 0
                    }
                    className="w-full rounded bg-[#294638] px-3 py-1.5 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
                  >
                    Apply Advance
                  </button>
                ) : (
                  <div className="flex gap-2">
                    <button
                      type="button"
                      onClick={handleSubmitDepositApplication}
                      disabled={submittingAction !== null}
                      className="flex-1 rounded bg-[#294638] px-2.5 py-1.5 text-xs font-semibold text-white disabled:opacity-50"
                    >
                      {submittingAction === "deposit"
                        ? "Applying..."
                        : "Confirm Apply"}
                    </button>
                    <button
                      type="button"
                      onClick={() => setDepositConfirming(false)}
                      className="rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs text-[#4c5b52]"
                    >
                      Cancel
                    </button>
                  </div>
                )}
              </div>

              {/* 4. Collect Posted Guest AR (V24) */}
              <div className="rounded-lg border border-[#e2e6de] bg-white p-3.5 space-y-2.5">
                <div>
                  <h4 className="text-xs font-semibold text-[#294638]">
                    Collect Posted Guest AR
                  </h4>
                  <p className="text-[11px] text-[#647269]">
                    Dr 1010/1020 Cash or Bank / Cr 1100 Guest AR. Available AR:{" "}
                    <strong>
                      {formatInr(summary.actualOutstandingReceivable)}
                    </strong>
                    .
                  </p>
                </div>

                <div className="space-y-2">
                  <input
                    type="number"
                    min="0.01"
                    step="0.01"
                    placeholder="Collection amount (INR)"
                    value={collectionAmount}
                    onChange={(e) => {
                      setCollectionAmount(e.target.value);
                      setCollectionConfirming(false);
                    }}
                    disabled={
                      submittingAction !== null ||
                      toAmountNumber(summary.actualOutstandingReceivable) <= 0
                    }
                    className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                  />
                  <select
                    value={collectionMethod}
                    onChange={(e) => {
                      setCollectionMethod(e.target.value as PaymentMethod);
                      setCollectionConfirming(false);
                    }}
                    disabled={
                      submittingAction !== null ||
                      toAmountNumber(summary.actualOutstandingReceivable) <= 0
                    }
                    aria-label="AR collection payment method"
                    className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                  >
                    <option value="CASH">CASH</option>
                    <option value="UPI">UPI</option>
                    <option value="BANK_TRANSFER">BANK_TRANSFER</option>
                  </select>
                  <input
                    type="date"
                    value={collectionDate}
                    onChange={(e) => setCollectionDate(e.target.value)}
                    disabled={
                      submittingAction !== null ||
                      toAmountNumber(summary.actualOutstandingReceivable) <= 0
                    }
                    aria-label="AR collection payment date"
                    className="w-full rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs"
                  />

                  {(collectionMethod === "UPI" ||
                    collectionMethod === "BANK_TRANSFER") && (
                    <div className="space-y-2 rounded bg-[#f8faf7] p-2.5 border border-[#e3e8e0]">
                      <p className="text-[10px] text-[#59675e]">
                        Manual verification against bank credit (not automated
                        bank reconciliation).
                      </p>
                      <input
                        type="text"
                        placeholder="UTR / Transaction Reference *"
                        value={collectionRef}
                        onChange={(e) => setCollectionRef(e.target.value)}
                        className="w-full rounded border border-[#d6ddd4] bg-white px-2 py-1 text-xs"
                      />
                      <input
                        type="text"
                        placeholder="Verification notes (e.g. bank SMS / statement) *"
                        value={collectionNotes}
                        onChange={(e) => setCollectionNotes(e.target.value)}
                        className="w-full rounded border border-[#d6ddd4] bg-white px-2 py-1 text-xs"
                      />
                      <label className="flex items-center gap-1.5 text-[11px] text-[#24382e]">
                        <input
                          type="checkbox"
                          checked={collectionVerified}
                          onChange={(e) =>
                            setCollectionVerified(e.target.checked)
                          }
                        />
                        <span>Verified against bank credit</span>
                      </label>
                    </div>
                  )}

                  {pendingIntent?.kind === "collection" ? (
                    <div className="space-y-1.5">
                      {pendingIntent.state === "EXPIRED" ? (
                        <p className="rounded bg-[#fff8e7] p-2 text-[11px] text-[#734a08]">
                          Intent locked: idempotency key expired without
                          confirmed match in ledger history.
                        </p>
                      ) : (
                        <button
                          type="button"
                          onClick={handleSubmitArCollection}
                          disabled={submittingAction !== null}
                          className="w-full rounded bg-[#855212] px-3 py-1.5 text-xs font-semibold text-white hover:bg-[#6f440e] disabled:opacity-50"
                        >
                          Retry with Same Key
                        </button>
                      )}
                      <button
                        type="button"
                        onClick={triggerRefresh}
                        disabled={loading}
                        className="w-full rounded border border-[#d6ddd4] px-3 py-1 text-[11px] text-[#4c5b52]"
                      >
                        Re-check Ledger History
                      </button>
                    </div>
                  ) : !collectionConfirming ? (
                    <button
                      type="button"
                      onClick={() => {
                        setActionError(null);
                        setCollectionConfirming(true);
                      }}
                      disabled={
                        submittingAction !== null ||
                        toAmountNumber(summary.actualOutstandingReceivable) <= 0
                      }
                      className="w-full rounded bg-[#294638] px-3 py-1.5 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
                    >
                      Review AR Collection
                    </button>
                  ) : (
                    <div className="flex gap-2">
                      <button
                        type="button"
                        onClick={handleSubmitArCollection}
                        disabled={submittingAction !== null}
                        className="flex-1 rounded bg-[#294638] px-2.5 py-1.5 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
                      >
                        {submittingAction === "collection"
                          ? "Posting..."
                          : "Confirm Collect AR"}
                      </button>
                      <button
                        type="button"
                        onClick={() => setCollectionConfirming(false)}
                        className="rounded border border-[#d6ddd4] px-2.5 py-1.5 text-xs text-[#4c5b52]"
                      >
                        Cancel
                      </button>
                    </div>
                  )}
                </div>
              </div>
            </div>
          )}

          {/* Scope Notice */}
          <p className="rounded-lg border border-[#e3e7df] bg-white px-3 py-2 text-[11px] text-[#5c6a61]">
            <strong>Accounting Scope:</strong> Advance Receipts credit Account
            2100, Earned Charges debit Account 1100 / credit 4000, Deposit
            Applications transfer 2100 to 1100, and Direct AR Collections settle
            Account 1100 (Dr 1010/1020). Refunds and reversals remain out of
            scope.
          </p>

          {/* D. Chronological Transaction Histories */}
          <div className="rounded-lg border border-[#e2e6de] bg-white p-3.5 space-y-3">
            <div className="flex flex-wrap gap-2 border-b border-[#ecefe9] pb-2">
              {(
                [
                  ["receipts", `Advance Receipts (${receipts.length})`],
                  ["earned", `Earned Charges (${earnedCharges.length})`],
                  ["applications", `Deposit Applications (${applications.length})`],
                  ["collections", `AR Collections (${collections.length})`],
                  ["lines", `Draft Lines (${folio.lines.length})`],
                ] as const
              ).map(([tabKey, label]) => (
                <button
                  key={tabKey}
                  type="button"
                  onClick={() => setActiveTab(tabKey)}
                  className={`rounded-md px-3 py-1 text-xs font-medium ${
                    activeTab === tabKey
                      ? "bg-[#294638] text-white"
                      : "bg-[#f4f6f3] text-[#4c5b52] hover:bg-[#e8ede6]"
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>

            {activeTab === "receipts" &&
              (receipts.length === 0 ? (
                <p className="text-xs text-[#7a877e]">
                  No advance receipts recorded.
                </p>
              ) : (
                <div className="space-y-2">
                  {receipts.map((r) => (
                    <div
                      key={r.id}
                      className="flex flex-wrap items-center justify-between gap-2 rounded border border-[#ecefe9] px-3 py-2 text-xs"
                    >
                      <div>
                        <span className="font-semibold text-[#1f2b24]">
                          {r.receiptNumber}
                        </span>{" "}
                        · {r.paymentMethod}
                        {r.externalReference ? ` · Ref: ${r.externalReference}` : ""}
                        {r.journalEntryNumber ? ` · JE: ${r.journalEntryNumber}` : ""}
                      </div>
                      <div className="flex items-center gap-2">
                        <span className="font-semibold text-[#294638]">
                          {formatInr(r.amount)}
                        </span>
                        <span className="rounded bg-[#eef2ec] px-1.5 py-0.5 text-[10px] font-medium text-[#294638]">
                          {r.status}
                        </span>
                      </div>
                    </div>
                  ))}
                </div>
              ))}

            {activeTab === "earned" &&
              (earnedCharges.length === 0 ? (
                <p className="text-xs text-[#7a877e]">
                  No earned accommodation charges posted yet.
                </p>
              ) : (
                <div className="space-y-2">
                  {earnedCharges.map((c) => (
                    <div
                      key={c.id}
                      className="flex flex-wrap items-center justify-between gap-2 rounded border border-[#ecefe9] px-3 py-2 text-xs"
                    >
                      <div>
                        <span className="font-semibold text-[#1f2b24]">
                          {c.chargeNumber}
                        </span>{" "}
                        · Night: {c.serviceDate}
                        {c.roomNumber ? ` · Room ${c.roomNumber}` : ""}
                        {c.journalEntryNumber ? ` · JE: ${c.journalEntryNumber}` : ""}
                      </div>
                      <div className="flex items-center gap-2">
                        <span className="font-semibold text-[#294638]">
                          {formatInr(c.amount)}
                        </span>
                        <span className="rounded bg-[#eef2ec] px-1.5 py-0.5 text-[10px] font-medium text-[#294638]">
                          {c.status}
                        </span>
                      </div>
                    </div>
                  ))}
                </div>
              ))}

            {activeTab === "applications" &&
              (applications.length === 0 ? (
                <p className="text-xs text-[#7a877e]">
                  No advance deposit applications posted yet.
                </p>
              ) : (
                <div className="space-y-2">
                  {applications.map((a) => (
                    <div
                      key={a.id}
                      className="flex flex-wrap items-center justify-between gap-2 rounded border border-[#ecefe9] px-3 py-2 text-xs"
                    >
                      <div>
                        <span className="font-semibold text-[#1f2b24]">
                          {a.applicationNumber}
                        </span>{" "}
                        {a.receiptNumber ? `· From ${a.receiptNumber}` : ""}
                        {a.journalEntryNumber ? ` · JE: ${a.journalEntryNumber}` : ""}
                      </div>
                      <div className="flex items-center gap-2">
                        <span className="font-semibold text-[#294638]">
                          {formatInr(a.amount)}
                        </span>
                        <span className="rounded bg-[#eef2ec] px-1.5 py-0.5 text-[10px] font-medium text-[#294638]">
                          {a.status}
                        </span>
                      </div>
                    </div>
                  ))}
                </div>
              ))}

            {activeTab === "collections" &&
              (collections.length === 0 ? (
                <p className="text-xs text-[#7a877e]">
                  No direct Guest AR collections posted yet.
                </p>
              ) : (
                <div className="space-y-2">
                  {collections.map((c) => (
                    <div
                      key={c.id}
                      className="flex flex-wrap items-center justify-between gap-2 rounded border border-[#ecefe9] px-3 py-2 text-xs"
                    >
                      <div>
                        <span className="font-semibold text-[#1f2b24]">
                          {c.collectionNumber}
                        </span>{" "}
                        · {c.paymentMethod} · {c.paymentDate}
                        {c.externalReference ? ` · Ref: ${c.externalReference}` : ""}
                        {c.journalEntryNumber ? ` · JE: ${c.journalEntryNumber}` : ""}
                      </div>
                      <div className="flex items-center gap-2">
                        <span className="font-semibold text-[#294638]">
                          {formatInr(c.amount)}
                        </span>
                        <span className="rounded bg-[#eef2ec] px-1.5 py-0.5 text-[10px] font-medium text-[#294638]">
                          {c.status}
                        </span>
                      </div>
                    </div>
                  ))}
                </div>
              ))}

            {activeTab === "lines" &&
              (folio.lines.length === 0 ? (
                <p className="text-xs text-[#7a877e]">
                  No draft or scheduled folio lines.
                </p>
              ) : (
                <div className="space-y-2">
                  {folio.lines.map((line) => (
                    <div
                      key={line.id}
                      className="flex flex-wrap items-center justify-between gap-2 rounded border border-[#ecefe9] px-3 py-2 text-xs"
                    >
                      <div>
                        <span className="font-semibold text-[#1f2b24]">
                          #{line.lineNumber} {line.description}
                        </span>{" "}
                        · {line.lineType}
                        {line.serviceDate ? ` · ${line.serviceDate}` : ""}
                      </div>
                      <div className="flex items-center gap-2">
                        <span className="font-semibold text-[#294638]">
                          {formatInr(line.amount)}
                        </span>
                        <span className="rounded bg-[#f0f2ef] px-1.5 py-0.5 text-[10px] font-medium text-[#4c5b52]">
                          {line.status}
                        </span>
                      </div>
                    </div>
                  ))}
                </div>
              ))}
          </div>
        </>
      )}
    </section>
  );
}
