"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { useParams, useRouter } from "next/navigation";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import { resolveFinanceSessionPropertyId, extractFinanceErrorMessage } from "@/lib/finance/client";

const UUID_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-[1-8][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i;
const field = "w-full rounded-lg border border-[#cbd5ca] bg-white p-3 text-sm";
type RefundBank = { id: string; accountLabel: string; bankName: string; maskedAccountNumber?: string; glAccountCode: string; currency: string; active: boolean };

export default function VerifiedRefundPayoutPage() {
  const router = useRouter();
  const { requestId } = useParams<{ requestId: string }>();
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [method, setMethod] = useState<"BANK_PAYMENT" | "CASH_PAYMENT">("BANK_PAYMENT");
  const [reference, setReference] = useState("");
  const [bankAccountId, setBankAccountId] = useState("");
  const [eligibleBanks, setEligibleBanks] = useState<RefundBank[]>([]);
  const [banksLoading, setBanksLoading] = useState(false);
  const [bankError, setBankError] = useState<string | null>(null);
  const [notes, setNotes] = useState("");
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
      if (session.error || !session.propertyId) setError(session.error?.message ?? "No authorized property");
      else setPropertyId(session.propertyId);
    })();
    return () => { active = false; };
  }, [router]);

  useEffect(() => {
    if (!propertyId) return;
    const abort = new AbortController();
    (async () => {
      setBanksLoading(true);
      setBankError(null);
      try {
        const response = await fetch(
          `/api/properties/${encodeURIComponent(propertyId)}/finance/refund-bank-accounts`,
          { cache: "no-store", signal: abort.signal }
        );
        if (response.status === 401) { router.replace("/login"); return; }
        if (!response.ok) throw new Error("Registered bank accounts could not be loaded.");
        const data: unknown = await response.json();
        if (!Array.isArray(data)) throw new Error("Invalid registered bank response.");
        const eligible = (data as RefundBank[]).filter(
          bank => bank && typeof bank.id === "string"
            && bank.active === true && bank.currency === "INR"
            && bank.glAccountCode === "1020"
        );
        if (!abort.signal.aborted) setEligibleBanks(eligible);
      } catch (reason) {
        if (!abort.signal.aborted) {
          setEligibleBanks([]);
          setBankError(reason instanceof Error ? reason.message : "Bank account lookup unavailable.");
        }
      } finally {
        if (!abort.signal.aborted) setBanksLoading(false);
      }
    })();
    return () => abort.abort();
  }, [propertyId, router]);

  async function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    if (!propertyId || busy || unknown || saved) return;
    setError(null);
    if (!UUID_RE.test(requestId) || !verified || !notes.trim()
        || (method === "BANK_PAYMENT" && (!reference.trim() || !UUID_RE.test(bankAccountId)))) {
      setError("An approved refund, independent disbursement verification and evidence are required.");
      return;
    }
    setBusy(true);
    try {
      const response = await fetch(
        `/api/properties/${encodeURIComponent(propertyId)}/finance/refund-requests/${encodeURIComponent(requestId)}/verified-payout`,
        { method: "POST", headers: { "Content-Type": "application/json" },
          body: JSON.stringify({
            paymentMethod: method,
            bankAccountId: method === "BANK_PAYMENT" ? bankAccountId.trim() : null,
            externalReference: method === "BANK_PAYMENT" ? reference.trim() : null,
            verificationNotes: notes.trim(),
            bankDebitVerified: method === "BANK_PAYMENT" && verified,
            cashDisbursedAcknowledged: method === "CASH_PAYMENT" && verified,
          }) }
      );
      if (response.status === 401) { router.replace("/login"); return; }
      if (!response.ok) {
        const msg = await extractFinanceErrorMessage(response, "Refund ledger posting could not be confirmed.");
        const uncertain = response.status === 409 || response.status >= 500;
        if (uncertain) setUnknown(true);
        setError(msg + (uncertain ? " Outcome unknown. Check refund and bank journal before retrying." : ""));
        return;
      }
      const data = await response.json() as { disbursementId?: string };
      if (!data.disbursementId) {
        setUnknown(true);
        setError("Posting outcome unknown. Verify ledger before retrying.");
        return;
      }
      setSaved(data.disbursementId);
    } catch {
      setUnknown(true);
      setError("Connection lost: posting outcome UNKNOWN. Do not attempt a second refund without reconciliation.");
    } finally { setBusy(false); }
  }

  return (
    <main className="min-h-screen bg-[#f5f6f3] text-[#24382e]">
      <header className="flex items-center justify-between border-b bg-white p-4">
        <div><Link className="text-sm underline" href="/dashboard/finance/refund-requests">← Refund evidence</Link>
          <h1 className="font-serif text-2xl">Record Verified Guest Refund</h1></div>
        <StaffHeader />
      </header>
      <section className="mx-auto max-w-xl space-y-5 p-5">
        <p className="break-all text-sm">Approved request: {requestId}</p>
        <div className="rounded-lg border border-red-300 bg-red-50 p-4 text-sm text-red-900">
          <strong>Record only AFTER money has already been returned to the guest and independently verified.</strong>
          This form does not send money. It posts a permanent, balanced accounting journal for a verified
          external cash disbursement or bank debit. The verifier must differ from both the requester and approver.
        </div>
        {error && <p role="alert" className="rounded-lg border border-red-300 bg-red-50 p-4 text-sm text-red-800">{error}</p>}
        {saved ? <div role="status" className="rounded-lg border bg-white p-5 text-sm">
          <strong>Verified external refund entered into the ledger.</strong>
          <p className="break-all">Record: {saved}</p>
          <p>Match the journal and bank/cash record during reconciliation.</p>
          <Link href="/dashboard/finance/refund-requests" className="underline">Return to evidence</Link>
        </div> :
        <form onSubmit={e => void submit(e)} className="space-y-4 rounded-lg border bg-white p-5">
          <label className="block text-sm">Method of refund already paid
            <select className={field} value={method} disabled={busy || unknown}
              onChange={e => { setMethod(e.target.value as "BANK_PAYMENT" | "CASH_PAYMENT"); setVerified(false); }}>
              <option value="BANK_PAYMENT">Confirmed bank debit</option>
              <option value="CASH_PAYMENT">Physically disbursed cash</option>
            </select>
          </label>
          {method === "BANK_PAYMENT" && <label className="block text-sm">Bank account actually debited
            <select className={field} required value={bankAccountId}
              disabled={busy || unknown || banksLoading || Boolean(bankError)}
              onChange={e => { setBankAccountId(e.target.value); setVerified(false); }}>
              <option value="">Select registered INR bank (GL 1020)</option>
              {eligibleBanks.map(bank => <option key={bank.id} value={bank.id}>
                {bank.accountLabel} — {bank.bankName}
                {bank.maskedAccountNumber ? ` (${bank.maskedAccountNumber})` : ""}
              </option>)}
            </select>
            {bankError && <span role="alert" className="mt-1 block text-red-700">{bankError}</span>}
            {!banksLoading && !bankError && eligibleBanks.length === 0 &&
              <span className="mt-1 block text-red-700">No eligible registered bank is available. Register the property bank before recording a bank refund.</span>}
          </label>}
          {method === "BANK_PAYMENT" && <label className="block text-sm">External bank debit / UTR reference
            <input className={field} required maxLength={128} value={reference} disabled={busy || unknown}
              onChange={e => setReference(e.target.value)} />
          </label>}
          <label className="block text-sm">Independent verification notes
            <textarea className={field} required maxLength={500} value={notes} disabled={busy || unknown}
              onChange={e => setNotes(e.target.value)} />
          </label>
          <label className="flex items-start gap-2 text-sm">
            <input type="checkbox" checked={verified} disabled={busy || unknown}
              onChange={e => setVerified(e.target.checked)} />
            {method === "BANK_PAYMENT"
              ? "I independently confirmed that the bank account was already debited for this refund."
              : "I independently witnessed or verified that the cash refund was already handed over."}
          </label>
          {unknown && <p className="text-sm font-bold text-red-700">Form locked; reconcile before retrying.</p>}
          <button type="submit" disabled={!propertyId || !verified || busy || unknown}
            className="rounded-lg bg-[#294638] px-5 py-3 text-sm font-semibold text-white disabled:opacity-50">
            {busy ? "Posting verified settlement…" : "Record already-paid refund in ledger"}
          </button>
        </form>}
      </section>
    </main>
  );
}
