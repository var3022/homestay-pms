"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { useParams, useRouter } from "next/navigation";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import { resolveFinanceSessionPropertyId, extractFinanceErrorMessage } from "@/lib/finance/client";

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const field = "w-full rounded-lg border border-[#cbd5ca] bg-white p-3 text-sm";

export default function RefundIndependentReviewPage() {
  const router = useRouter();
  const { requestId } = useParams<{ requestId: string }>();
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [decision, setDecision] = useState<"APPROVED" | "REJECTED">("REJECTED");
  const [reason, setReason] = useState("");
  const [evidence, setEvidence] = useState("");
  const [verified, setVerified] = useState(false);
  const [busy, setBusy] = useState(false);
  const [unknown, setUnknown] = useState(false);
  const [saved, setSaved] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let active = true;
    (async () => {
      const session = await resolveFinanceSessionPropertyId(() => router.replace("/login"));
      if (!active) return;
      if (session.error || !session.propertyId) {
        setError(session.error?.message ?? "No authorized property");
      } else {
        setPropertyId(session.propertyId);
      }
    })();
    return () => { active = false; };
  }, [router]);

  async function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!propertyId || busy || unknown || saved) return;
    setError(null);
    if (!UUID_RE.test(requestId) || !verified || !reason.trim() || !evidence.trim()) {
      setError("A valid request, independent review confirmation, reason and evidence are required.");
      return;
    }
    setBusy(true);
    try {
      const response = await fetch(
        `/api/properties/${encodeURIComponent(propertyId)}/finance/refund-requests/${encodeURIComponent(requestId)}/review`,
        { method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ decision, reason: reason.trim(), evidenceReference: evidence.trim() }) }
      );
      if (response.status === 401) { router.replace("/login"); return; }
      if (!response.ok) {
        const msg = await extractFinanceErrorMessage(response, "Review outcome could not be confirmed.");
        const uncertain = response.status >= 500 || response.status === 409;
        if (uncertain) setUnknown(true);
        setError(msg + (uncertain ? " Check the audit records before any retry." : ""));
        return;
      }
      const body = await response.json() as { decisionId?: string };
      if (!body.decisionId) {
        setUnknown(true);
        setError("Review status unknown. Verify the audit records before retrying.");
        return;
      }
      setSaved(body.decisionId);
    } catch {
      setUnknown(true);
      setError("Network failure. Review status UNKNOWN; do not submit another decision before reconciliation.");
    } finally { setBusy(false); }
  }

  return (
    <main className="min-h-screen bg-[#f5f6f3] text-[#24382e]">
      <header className="flex items-center justify-between border-b bg-white p-4">
        <div><Link className="text-sm underline" href="/dashboard/finance/refund-requests">← Refund evidence</Link>
          <h1 className="font-serif text-2xl">Independent Refund Review</h1></div>
        <StaffHeader />
      </header>
      <section className="mx-auto max-w-xl space-y-5 p-5">
        <p className="break-all text-sm">Refund request: {requestId}</p>
        <div className="rounded-lg border border-amber-300 bg-amber-50 p-4 text-sm">
          Administrative decision evidence only. Even APPROVED does not initiate, post or confirm a payment.
          You must not be the requester. Source balances and staff roles are checked again by the database.
        </div>
        {error && <div role="alert" className="rounded-lg border border-red-300 bg-red-50 p-4 text-sm text-red-800">{error}</div>}
        {saved ? <div role="status" className="rounded-lg border bg-white p-5 text-sm">
          <strong>{decision} decision recorded.</strong>
          <p className="break-all">Decision reference: {saved}</p>
          <p>No money has been paid or transferred.</p>
          <Link href="/dashboard/finance/refund-requests" className="underline">Return to evidence</Link>
        </div> :
        <form onSubmit={e => void submit(e)} className="space-y-4 rounded-lg border bg-white p-5">
          <label className="block text-sm">Decision
            <select className={field} value={decision} disabled={busy || unknown}
              onChange={e => { setDecision(e.target.value as "APPROVED" | "REJECTED"); setVerified(false); }}>
              <option value="REJECTED">Reject request</option>
              <option value="APPROVED">Approve request for further checks (NOT payout)</option>
            </select>
          </label>
          <label className="block text-sm">Independent review reason
            <textarea className={field} maxLength={500} required value={reason} disabled={busy || unknown}
              onChange={e => setReason(e.target.value)} />
          </label>
          <label className="block text-sm">Review evidence reference
            <input className={field} maxLength={255} required value={evidence} disabled={busy || unknown}
              onChange={e => setEvidence(e.target.value)} />
          </label>
          <label className="flex items-start gap-2 text-sm">
            <input type="checkbox" checked={verified} disabled={busy || unknown}
              onChange={e => setVerified(e.target.checked)} />
            I independently reviewed the original payment, request reason and evidence. I am not the requester.
          </label>
          {unknown && <p className="text-sm font-bold text-red-700">Form locked. Verify the audit record before retrying.</p>}
          <button type="submit" disabled={!propertyId || !verified || busy || unknown}
            className="rounded-lg bg-[#294638] px-5 py-3 text-sm font-semibold text-white disabled:opacity-50">
            {busy ? "Recording decision…" : "Save independent review (no payout)"}
          </button>
        </form>}
      </section>
    </main>
  );
}
