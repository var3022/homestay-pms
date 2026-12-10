"use client";

import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import { resolveFinanceSessionPropertyId, extractFinanceErrorMessage } from "@/lib/finance/client";

type Bill = {
  id: string; expenseNumber: string; vendorName: string | null;
  description: string; amount: string; paymentType: string; currency: string;
};
type Summary = {
  operatingExpenseId: string; expenseNumber: string; vendorName: string;
  originalBillAmount: string; totalPostedPayments: string;
  outstandingPayable: string; derivedPaymentStatus: string;
  currency: string;
};

function inrPaise(value: string): bigint | null {
  if (!/^(?:0|[1-9]\d{0,11})(?:\.\d{1,2})?$/.test(value)) return null;
  const [whole, decimal = ""] = value.split(".");
  return BigInt(whole) * BigInt(100) + BigInt(decimal.padEnd(2, "0"));
}

function indiaToday(): string {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Kolkata", year: "numeric", month: "2-digit", day: "2-digit",
  }).formatToParts(new Date());
  const pick = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return `${pick("year")}-${pick("month")}-${pick("day")}`;
}

const inputClass = "w-full rounded-lg border border-[#d8e1d7] bg-white px-3 py-2.5 text-sm text-[#223b2d]";
function base(propertyId: string, expenseId: string): string {
  return `/api/properties/${encodeURIComponent(propertyId)}/expenses/${encodeURIComponent(expenseId)}`;
}

export default function SupplierPaymentsPage() {
  const router = useRouter();
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [bills, setBills] = useState<Bill[]>([]);
  const [billId, setBillId] = useState("");
  const [summary, setSummary] = useState<Summary | null>(null);
  const [loading, setLoading] = useState(true);
  const [checking, setChecking] = useState(false);
  const [posting, setPosting] = useState(false);
  const [uncertain, setUncertain] = useState(false);
  const [postingKey, setPostingKey] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<string | null>(null);
  const [amount, setAmount] = useState("");
  const [method, setMethod] = useState<"CASH_PAYMENT" | "BANK_PAYMENT">("BANK_PAYMENT");
  const [paymentDate, setPaymentDate] = useState(indiaToday);
  const [accountingDate, setAccountingDate] = useState(indiaToday);
  const [externalReference, setExternalReference] = useState("");
  const [verificationNotes, setVerificationNotes] = useState("");
  const [verified, setVerified] = useState(false);

  const loadBills = useCallback(async (id: string) => {
    const response = await fetch(`/api/properties/${encodeURIComponent(id)}/expenses`, { cache: "no-store" });
    if (response.status === 401) { router.replace("/login"); return; }
    if (!response.ok) throw new Error(await extractFinanceErrorMessage(response, "Could not load supplier bills."));
    const data = (await response.json()) as Bill[];
    setBills(Array.isArray(data) ? data.filter((bill) => bill.paymentType === "VENDOR_BILL_UNPAID") : []);
  }, [router]);

  const loadSummary = useCallback(async (prop: string, expense: string) => {
    const response = await fetch(`${base(prop, expense)}/payment-summary`, { cache: "no-store" });
    if (response.status === 401) { router.replace("/login"); return null; }
    if (!response.ok) throw new Error(await extractFinanceErrorMessage(response, "Cannot verify supplier bill balance."));
    const data = (await response.json()) as Summary;
    if (data.operatingExpenseId !== expense || data.currency !== "INR") {
      throw new Error("Bill identity or currency mismatch. Payment blocked.");
    }
    return data;
  }, [router]);

  useEffect(() => {
    let active = true;
    (async () => {
      try {
        const session = await resolveFinanceSessionPropertyId(() => router.replace("/login"));
        if (!active) return;
        if (!session.propertyId) throw new Error(session.error?.message ?? "No authorized property.");
        setPropertyId(session.propertyId);
        await loadBills(session.propertyId);
      } catch (e) {
        if (active) setError(e instanceof Error ? e.message : "Could not initialize supplier payments.");
      } finally { if (active) setLoading(false); }
    })();
    return () => { active = false; };
  }, [router, loadBills]);

  async function selectBill(id: string) {
    if (!propertyId || posting || uncertain) return;
    setBillId(id);
    setSummary(null);
    setResult(null);
    setError(null);
    setPostingKey(null);
    setAmount("");
    setVerified(false);
    if (!id) return;
    setChecking(true);
    try {
      const next = await loadSummary(propertyId, id);
      setSummary(next);
    } catch (e) {
      setError(e instanceof Error ? e.message : "Bill balance unavailable.");
    } finally { setChecking(false); }
  }

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!propertyId || !billId || !summary || posting || uncertain || checking) return;
    setError(null);
    setResult(null);
    const requested = inrPaise(amount);
    const outstanding = inrPaise(String(summary.outstandingPayable));
    if (requested === null || outstanding === null || requested <= BigInt(0) || requested > outstanding) {
      setError("Payment must be positive and cannot exceed the verified outstanding bill balance.");
      return;
    }
    if (!verified || !verificationNotes.trim()) {
      setError("Independent payment confirmation and verification notes are mandatory.");
      return;
    }
    if (!paymentDate || !accountingDate || (method === "BANK_PAYMENT" && !externalReference.trim())) {
      setError("Enter both dates and a bank transaction reference for bank payments.");
      return;
    }
    const key = postingKey ?? crypto.randomUUID();
    setPostingKey(key);
    setPosting(true);
    try {
      const response = await fetch(`${base(propertyId, billId)}/payments`, {
        method: "POST",
        headers: { "Content-Type": "application/json", "Idempotency-Key": key },
        body: JSON.stringify({
          paymentMethod: method, amount, currency: "INR", paymentDate, accountingDate,
          externalReference: method === "BANK_PAYMENT" ? externalReference.trim() : null,
          cashDisbursementAcknowledged: method === "CASH_PAYMENT" && verified,
          bankDebitVerified: method === "BANK_PAYMENT" && verified,
          verificationNotes: verificationNotes.trim(),
        }),
      });
      if (response.status === 401) { setUncertain(true); router.replace("/login"); return; }
      if (!response.ok) {
        const message = await extractFinanceErrorMessage(response, "Supplier payment was not confirmed.");
        const unknown = response.status >= 500 || response.status === 409;
        setUncertain(unknown);
        setError(message + (unknown ? " Verify the bank and ledger before any retry." : ""));
        return;
      }
      const posted = (await response.json()) as { id?: string };
      setResult(`Payment recorded${posted.id ? ` (record ${posted.id})` : ""}. Verify the journal and new outstanding balance.`);
      setPostingKey(null);
      setVerified(false);
      setAmount("");
      setExternalReference("");
      setVerificationNotes("");
      try {
        setSummary(await loadSummary(propertyId, billId));
        await loadBills(propertyId);
      } catch {
        setSummary(null);
        setError("Payment recorded, but the updated balance could not be loaded. Verify the ledger before posting more.");
      }
    } catch {
      setUncertain(true);
      setError("Payment outcome UNKNOWN. Do not retry or change the bill until you independently verify the journal and bank.");
    } finally { setPosting(false); }
  }

  return (
    <main className="min-h-screen bg-[#f5f6f3] text-[#233b2e]">
      <header className="flex items-center justify-between border-b bg-white px-5 py-4">
        <div><Link href="/dashboard/finance" className="text-sm text-[#466952] hover:underline">← Finance overview</Link>
          <h1 className="font-serif text-2xl">Pay Supplier Bills</h1></div>
        <StaffHeader />
      </header>
      <div className="mx-auto max-w-3xl space-y-5 px-4 py-6">
        <p className="text-sm text-[#55695d]">Only verified, unpaid vendor bills are eligible. The server independently validates available balance, posting authorization, accounting periods and duplicate requests.</p>
        {error && <div role="alert" className="rounded-lg border border-red-300 bg-red-50 p-4 text-sm text-red-800">{error}</div>}
        {result && <div role="status" className="rounded-lg border border-green-300 bg-green-50 p-4 text-sm">{result}</div>}
        {uncertain && <div role="alert" className="rounded-lg border border-amber-400 bg-amber-50 p-4 text-sm">Posting status is uncertain. This form is locked to prevent a duplicate disbursement. Reconcile the bank and journal before attempting a new entry.</div>}
        {loading ? <p>Loading authorized supplier bills…</p> : !propertyId ? <p>No authorized property available.</p> : (
          <section className="rounded-xl border bg-white p-5">
            <label className="block space-y-1 text-sm">Unpaid vendor bill
              <select className={inputClass} value={billId} disabled={posting || uncertain || checking} onChange={(e) => void selectBill(e.target.value)}>
                <option value="">Select a bill</option>
                {bills.map((bill) => <option key={bill.id} value={bill.id}>{bill.expenseNumber} — {bill.vendorName ?? "Vendor"} — {bill.description}</option>)}
              </select>
            </label>
            {checking && <p className="mt-3 text-sm">Verifying current outstanding balance…</p>}
            {summary && (
              <>
                <dl className="my-5 grid grid-cols-2 gap-3 rounded-lg bg-[#f5f6f3] p-4 text-sm">
                  <div><dt>Original bill</dt><dd className="font-semibold">₹{summary.originalBillAmount}</dd></div>
                  <div><dt>Already paid</dt><dd className="font-semibold">₹{summary.totalPostedPayments}</dd></div>
                  <div><dt>Outstanding</dt><dd className="font-semibold">₹{summary.outstandingPayable}</dd></div>
                  <div><dt>Status</dt><dd className="font-semibold">{summary.derivedPaymentStatus.replaceAll("_", " ")}</dd></div>
                </dl>
                <form className="grid gap-4 sm:grid-cols-2" onSubmit={(e) => void submit(e)}>
                  <label className="space-y-1 text-sm">Amount (INR)<input required className={inputClass} inputMode="decimal" value={amount} disabled={posting || uncertain} onChange={(e) => { setAmount(e.target.value); setPostingKey(null); }} placeholder="0.00" /></label>
                  <label className="space-y-1 text-sm">Payment method<select className={inputClass} value={method} disabled={posting || uncertain} onChange={(e) => {setMethod(e.target.value as "CASH_PAYMENT" | "BANK_PAYMENT");setVerified(false);setPostingKey(null);}}>
                    <option value="BANK_PAYMENT">Verified bank debit</option><option value="CASH_PAYMENT">Cash disbursed</option>
                  </select></label>
                  <label className="space-y-1 text-sm">Payment date<input required type="date" className={inputClass} value={paymentDate} disabled={posting || uncertain} onChange={(e) => { setPaymentDate(e.target.value); setPostingKey(null); }} /></label>
                  <label className="space-y-1 text-sm">Accounting date<input required type="date" className={inputClass} value={accountingDate} disabled={posting || uncertain} onChange={(e) => { setAccountingDate(e.target.value); setPostingKey(null); }} /></label>
                  {method === "BANK_PAYMENT" && <label className="space-y-1 text-sm sm:col-span-2">Bank reference<input required className={inputClass} value={externalReference} disabled={posting || uncertain} maxLength={128} onChange={(e) => { setExternalReference(e.target.value); setPostingKey(null); }} /></label>}
                  <label className="space-y-1 text-sm sm:col-span-2">Verification notes<textarea required className={inputClass} value={verificationNotes} disabled={posting || uncertain} onChange={(e) => { setVerificationNotes(e.target.value); setPostingKey(null); }} maxLength={500} /></label>
                  <label className="flex items-start gap-2 text-sm sm:col-span-2"><input type="checkbox" className="mt-1" checked={verified} disabled={posting || uncertain} onChange={(e) => { setVerified(e.target.checked); setPostingKey(null); }} /><span>I independently verified that this {method === "BANK_PAYMENT" ? "bank debit has occurred" : "cash has been physically paid"}. This is not merely a payment instruction.</span></label>
                  <button type="submit" disabled={posting || uncertain || !verified || (inrPaise(String(summary.outstandingPayable)) ?? BigInt(0)) <= BigInt(0)} className="rounded-lg bg-[#294638] px-5 py-3 text-sm font-semibold text-white disabled:opacity-40 sm:col-span-2">{posting ? "Recording…" : "Record verified supplier payment"}</button>
                </form>
              </>
            )}
          </section>
        )}
      </div>
    </main>
  );
}
