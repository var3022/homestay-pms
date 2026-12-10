"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import { resolveFinanceSessionPropertyId, extractFinanceErrorMessage } from "@/lib/finance/client";

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const INR_RE = /^(?:0|[1-9]\d{0,11})(?:\.\d{1,2})?$/;
const field = "w-full rounded-lg border border-[#cbd5ca] bg-white p-3 text-sm";

export default function NewAdvanceRefundRequestPage() {
  const router = useRouter();
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [folioId, setFolioId] = useState("");
  const [receiptId, setReceiptId] = useState("");
  const [amount, setAmount] = useState("");
  const [reason, setReason] = useState("");
  const [evidence, setEvidence] = useState("");
  const [key, setKey] = useState("");
  const [posting, setPosting] = useState(false);
  const [unknown, setUnknown] = useState(false);
  const [done, setDone] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    (async () => {
      const res = await resolveFinanceSessionPropertyId(() => router.replace("/login"));
      if (!active) return;
      if (res.error || !res.propertyId) setError(res.error?.message ?? "No authorized property");
      else setPropertyId(res.propertyId);
    })();
    return () => { active = false; };
  }, [router]);

  async function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!propertyId || posting || unknown || done) return;
    setError(null);
    if (!UUID_RE.test(folioId) || !UUID_RE.test(receiptId) ||
        !INR_RE.test(amount) || !/[1-9]/.test(amount) ||
        !reason.trim() || !evidence.trim()) {
      setError("Enter the exact folio/receipt IDs, a positive INR amount and supporting reasons/evidence.");
      return;
    }
    const requestKey = key || crypto.randomUUID();
    setKey(requestKey);
    setPosting(true);
    try {
      const response = await fetch(
        `/api/properties/${encodeURIComponent(propertyId)}/finance/refund-requests/advance`,
        { method: "POST",
          headers: { "Content-Type": "application/json", "Idempotency-Key": requestKey },
          body: JSON.stringify({
            folioId: folioId.trim(),
            originalAdvanceReceiptId: receiptId.trim(),
            amount: amount.trim(), reason: reason.trim(), evidenceReference: evidence.trim(),
          }),
        }
      );
      if (response.status === 401) { router.replace("/login"); return; }
      if (!response.ok) {
        const msg = await extractFinanceErrorMessage(response, "Refund request was not confirmed.");
        if (response.status >= 500 || response.status === 409) setUnknown(true);
        setError(msg + (response.status >= 500 || response.status === 409
          ? " Outcome uncertain. Verify the evidence ledger before any retry." : ""));
        return;
      }
      const body = await response.json() as { requestId?: string };
      if (!body.requestId) {
        setUnknown(true);
        setError("Request outcome uncertain. Verify the refund records before retrying.");
        return;
      }
      setDone(body.requestId);
    } catch {
      setUnknown(true);
      setError("Connection lost; request status UNKNOWN. Do not submit again without reconciling.");
    } finally {
      setPosting(false);
    }
  }

  return (
    <main className="min-h-screen bg-[#f5f6f3] text-[#24382e]">
      <header className="flex items-center justify-between border-b bg-white px-5 py-4">
        <div>
          <Link href="/dashboard/finance/refund-requests" className="text-sm underline">← Refund evidence</Link>
          <h1 className="font-serif text-2xl">Request Unapplied Advance Refund</h1>
        </div>
        <StaffHeader />
      </header>
      <section className="mx-auto max-w-xl space-y-5 p-5">
        <div className="rounded-lg border border-amber-300 bg-amber-50 p-4 text-sm">
          This creates a pending refund request only. It does not approve, reverse, disburse or transfer any money.
          Enter the original POSTED advance receipt, not a settled room-charge collection.
        </div>
        {error && <p role="alert" className="rounded-lg border border-red-300 bg-red-50 p-4 text-sm text-red-800">{error}</p>}
        {done ? <div role="status" className="rounded-lg border bg-white p-5 text-sm">
          <p className="font-bold">Pending refund request saved.</p>
          <p className="break-all">Request: {done}</p>
          <p>No money has been refunded.</p>
          <Link className="mt-3 inline-block underline" href="/dashboard/finance/refund-requests">Back to audit evidence</Link>
        </div> :
        <form onSubmit={(e) => void submit(e)} className="space-y-4 rounded-lg border bg-white p-5">
          <label className="block text-sm">Guest folio UUID
            <input className={field} required value={folioId} disabled={posting || unknown}
              onChange={e => { setFolioId(e.target.value); setKey(""); }} />
          </label>
          <label className="block text-sm">Original posted advance receipt UUID
            <input className={field} required value={receiptId} disabled={posting || unknown}
              onChange={e => { setReceiptId(e.target.value); setKey(""); }} />
          </label>
          <label className="block text-sm">Requested refund (INR)
            <input className={field} required inputMode="decimal" value={amount} disabled={posting || unknown}
              onChange={e => { setAmount(e.target.value); setKey(""); }} placeholder="0.00" />
          </label>
          <label className="block text-sm">Reason
            <textarea className={field} required maxLength={500} value={reason} disabled={posting || unknown}
              onChange={e => { setReason(e.target.value); setKey(""); }} />
          </label>
          <label className="block text-sm">Supporting evidence reference
            <input className={field} required maxLength={255} value={evidence} disabled={posting || unknown}
              onChange={e => { setEvidence(e.target.value); setKey(""); }}
              placeholder="Statement, receipt, or cancellation evidence" />
          </label>
          {unknown && <p className="text-sm font-bold text-red-700">Form locked pending reconciliation. Do not create a second request.</p>}
          <button type="submit" disabled={!propertyId || posting || unknown}
            className="rounded-lg bg-[#294638] px-5 py-3 text-sm font-semibold text-white disabled:opacity-50">
            {posting ? "Recording request…" : "Record refund request (no payout)"}
          </button>
        </form>}
      </section>
    </main>
  );
}
