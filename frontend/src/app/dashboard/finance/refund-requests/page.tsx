"use client";

import { useEffect, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import {
  resolveFinanceSessionPropertyId,
  mapFinanceErrorResponse,
} from "@/lib/finance/client";

type RefundEvidence = {
  requestId: string;
  folioId: string;
  originalPaymentId: string;
  sourceType: string;
  amount: string;
  currency: string;
  requestStatus: string;
  reason: string;
  evidenceReference: string;
  requestedAt: string;
  reviewDecision: string | null;
  reviewedAt: string | null;
  disbursementId: string | null;
  registeredBankAccountId: string | null;
  disbursementMethod: string | null;
  journalEntryId: string | null;
  verifiedAt: string | null;
};

export default function RefundEvidencePage() {
  const router = useRouter();
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [rows, setRows] = useState<RefundEvidence[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [refresh, setRefresh] = useState(0);
  const [loading, setLoading] = useState(true);

  useEffect(() => {
    let active = true;
    (async () => {
      const session = await resolveFinanceSessionPropertyId(() => router.replace("/login"));
      if (!active) return;
      if (session.error || !session.propertyId) {
        setError(session.error?.message ?? "No authorized property found for this session.");
        setLoading(false);
      } else {
        setPropertyId(session.propertyId);
      }
    })();
    return () => { active = false; };
  }, [router]);

  useEffect(() => {
    if (!propertyId) return;
    const controller = new AbortController();
    (async () => {
      setLoading(true);
      setError(null);
      try {
        const response = await fetch(
          `/api/properties/${encodeURIComponent(propertyId)}/finance/refund-requests`,
          { cache: "no-store", signal: controller.signal }
        );
        if (response.status === 401) {
          router.replace("/login");
          return;
        }
        if (!response.ok) {
          const mapped = await mapFinanceErrorResponse(
            response, "Unable to load refund evidence."
          );
          throw new Error(mapped.message);
        }
        const items: unknown = await response.json();
        if (!Array.isArray(items)) throw new Error("Invalid refund evidence response.");
        if (!controller.signal.aborted) setRows(items as RefundEvidence[]);
      } catch (e) {
        if (!controller.signal.aborted) {
          setRows(null);
          setError(e instanceof Error ? e.message : "Refund evidence unavailable.");
        }
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    })();
    return () => controller.abort();
  }, [propertyId, refresh, router]);

  return (
    <main className="min-h-screen bg-[#f5f6f3] text-[#24382e]">
      <div className="border-b bg-white px-5 py-4">
        <div className="mx-auto flex max-w-6xl items-center justify-between gap-4">
          <div>
            <Link href="/dashboard/finance" className="text-sm text-[#526a58] hover:underline">
              ← Finance overview
            </Link>
            <h1 className="font-serif text-2xl">Guest Refund Evidence</h1>
          </div>
          <StaffHeader />
        </div>
      </div>
      <section className="mx-auto max-w-6xl space-y-5 p-5">
        <div className="rounded-lg border border-amber-300 bg-amber-50 p-4 text-sm text-amber-900">
          A refund decision is NOT proof of payout. Settlement status is shown separately only when
          an external cash/bank refund has already been independently verified and posted to the journal.
          This system does not initiate bank transfers or make payments.
        </div>
        <div className="flex items-center justify-between">
          <p className="text-sm text-[#58685e]">Latest 100 source-linked refund requests for your authorized property.</p>
          <div className="flex items-center gap-3">
            <Link href="/dashboard/finance/refund-requests/new" className="rounded-lg border border-[#294638] px-4 py-2 text-sm">
              Request Advance Refund
            </Link>
          <button type="button" onClick={() => setRefresh(v => v + 1)}
            disabled={!propertyId || loading}
            className="rounded-lg border border-[#b4c1b8] bg-white px-4 py-2 text-sm disabled:opacity-50">
            Refresh
          </button>
          </div>
        </div>
        {error && <p role="alert" className="rounded-lg border border-red-300 bg-red-50 p-4 text-sm text-red-800">{error}</p>}
        {loading ? <p role="status">Loading refund evidence…</p> :
          rows?.length === 0 ? <p className="rounded-lg border bg-white p-5 text-sm">No refund requests have been recorded.</p> :
          rows && <div className="overflow-x-auto rounded-lg border bg-white">
            <table className="w-full min-w-[780px] text-left text-sm">
              <thead className="border-b bg-[#eef2ed]">
                <tr><th className="p-3">Requested</th><th className="p-3">Source</th>
                  <th className="p-3">Amount</th><th className="p-3">Decision</th>
                  <th className="p-3">Reason / Evidence</th>
                  <th className="p-3">Settlement</th><th className="p-3">Action</th></tr>
              </thead>
              <tbody>{rows.map(row => (
                <tr className="border-b last:border-0" key={row.requestId}>
                  <td className="p-3 align-top">{row.requestedAt?.slice(0, 10) ?? "—"}
                    <span className="mt-1 block text-xs text-[#63776b]">Request {row.requestId}</span></td>
                  <td className="p-3 align-top">{row.sourceType?.replaceAll("_", " ")}
                    <span className="mt-1 block text-xs text-[#63776b]">Original payment: {row.originalPaymentId}</span></td>
                  <td className="p-3 align-top font-medium">{row.currency} {row.amount}</td>
                  <td className="p-3 align-top">
                    {row.reviewDecision ?? "Not reviewed"}
                    <span className="mt-1 block text-xs text-[#63776b]">{row.reviewedAt?.slice(0, 10) ?? ""}</span>
                  </td>
                  <td className="p-3 align-top">{row.reason}
                    <span className="mt-1 block text-xs text-[#63776b]">{row.evidenceReference}</span></td>
                  <td className="p-3 align-top">
                    {row.disbursementId ? <><strong>Verified external payout posted</strong>
                      <span className="mt-1 block break-all text-xs">Journal {row.journalEntryId}</span>
                      <span className="mt-1 block text-xs">{row.disbursementMethod} • {row.verifiedAt?.slice(0, 10)}</span>
                      {row.registeredBankAccountId && <span className="mt-1 block break-all text-xs">Registered bank {row.registeredBankAccountId}</span>}</>
                      : <span className="text-xs">No verified payout posted</span>}
                  </td>
                  <td className="p-3 align-top">
                    {!row.reviewDecision && row.sourceType === "UNAPPLIED_ADVANCE" ?
                      <Link className="underline" href={`/dashboard/finance/refund-requests/${encodeURIComponent(row.requestId)}/review`}>Independent review</Link>
                      : row.reviewDecision === "APPROVED" && !row.disbursementId ?
                      <Link className="underline" href={`/dashboard/finance/refund-requests/${encodeURIComponent(row.requestId)}/verified-payout`}>Record verified payout</Link>
                      : <span className="text-xs">No action</span>}
                  </td>
                </tr>
              ))}</tbody>
            </table>
          </div>}
      </section>
    </main>
  );
}
