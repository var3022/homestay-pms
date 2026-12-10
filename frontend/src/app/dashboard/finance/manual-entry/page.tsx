"use client";

import { useCallback, useEffect, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import { resolveFinanceSessionPropertyId, extractFinanceErrorMessage } from "@/lib/finance/client";

type Owner = { id: string; ownerName: string };
type Vendor = { id: string; vendorName: string };
type Mode = "capital" | "expense";

const EXPENSE_CATEGORIES = [
  "RENT_LEASE", "UTILITIES", "SALARIES_WAGES", "CLEANING_SUPPLIES",
  "GUEST_AMENITIES", "MAINTENANCE_REPAIRS", "MARKETING_ADVERTISING",
  "LAUNDRY_HOUSEKEEPING", "OTA_PAYMENT_COMMISSIONS", "GENERAL_OPERATING_SUPPLIES",
];

function api(propertyId: string, resource: string): string {
  return `/api/properties/${encodeURIComponent(propertyId)}/${resource}`;
}

function dateToday(): string {
  // Staff can always change the accounting date for authorized historical entries.
  const today = new Date();
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: "Asia/Kolkata", year: "numeric", month: "2-digit", day: "2-digit",
  }).formatToParts(today);
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return `${get("year")}-${get("month")}-${get("day")}`;
}

function hasPositiveAmount(value: string): boolean {
  return /^(?:0*[1-9]\d{0,11}|0*)(?:\.\d{1,2})?$/.test(value) && Number(value) > 0;
}

export default function ManualFinanceEntryPage() {
  const router = useRouter();
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [loading, setLoading] = useState(true);
  const [posting, setPosting] = useState(false);
  const [mode, setMode] = useState<Mode>("capital");
  const [owners, setOwners] = useState<Owner[]>([]);
  const [vendors, setVendors] = useState<Vendor[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<string | null>(null);
  const [uncertain, setUncertain] = useState(false);
  const [postingKey, setPostingKey] = useState<string | null>(null);

  const [ownerName, setOwnerName] = useState("");
  const [vendorName, setVendorName] = useState("");
  const [ownerId, setOwnerId] = useState("");
  const [vendorId, setVendorId] = useState("");
  const [amount, setAmount] = useState("");
  const [transactionDate, setTransactionDate] = useState(dateToday);
  const [accountingDate, setAccountingDate] = useState(dateToday);
  const [method, setMethod] = useState("CASH_CONTRIBUTION");
  const [category, setCategory] = useState("UTILITIES");
  const [paymentType, setPaymentType] = useState("CASH_PAID");
  const [description, setDescription] = useState("");
  const [evidenceReference, setEvidenceReference] = useState("");
  const [invoice, setInvoice] = useState("");
  const [externalReference, setExternalReference] = useState("");
  const [verificationNotes, setVerificationNotes] = useState("");
  const [nonCapitalConfirmed, setNonCapitalConfirmed] = useState(false);
  const [receiptVerified, setReceiptVerified] = useState(false);
  const [classificationRationale, setClassificationRationale] = useState("");

  const loadRegisters = useCallback(async (id: string) => {
    const [ownerRes, vendorRes] = await Promise.all([
      fetch(api(id, "owners"), { cache: "no-store" }),
      fetch(api(id, "vendors"), { cache: "no-store" }),
    ]);
    if (ownerRes.status === 401 || vendorRes.status === 401) {
      router.replace("/login");
      return;
    }
    if (!ownerRes.ok || !vendorRes.ok) {
      throw new Error("Cannot load the authorized owners/vendors for this property.");
    }
    const ownerData = (await ownerRes.json()) as Owner[];
    const vendorData = (await vendorRes.json()) as Vendor[];
    setOwners(Array.isArray(ownerData) ? ownerData : []);
    setVendors(Array.isArray(vendorData) ? vendorData : []);
  }, [router]);

  useEffect(() => {
    let active = true;
    (async () => {
      const res = await resolveFinanceSessionPropertyId(() => router.replace("/login"));
      if (!active) return;
      if (!res.propertyId) {
        setError(res.error?.message ?? "Unable to resolve the property.");
        setLoading(false);
        return;
      }
      setPropertyId(res.propertyId);
      try { await loadRegisters(res.propertyId); }
      catch (e) { if (active) setError(e instanceof Error ? e.message : "Unable to load registers."); }
      if (active) setLoading(false);
    })();
    return () => { active = false; };
  }, [loadRegisters, router]);

  function clearPostingState() {
    // Once a request has uncertain status, retain its original idempotency key.
    // Editing a field must never generate a new posting identity until staff verify the ledger.
    if (!uncertain) setPostingKey(null);
    setResult(null);
    if (!uncertain) setError(null);
  }

  async function register(resource: "owners" | "vendors", name: string) {
    if (!propertyId || !name.trim() || posting) return;
    setPosting(true);
    setError(null);
    try {
      const body = resource === "owners" ? { ownerName: name.trim() } : { vendorName: name.trim() };
      const response = await fetch(api(propertyId, resource), {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(body),
      });
      if (response.status === 401) { router.replace("/login"); return; }
      if (!response.ok) throw new Error(await extractFinanceErrorMessage(response, "Registration failed."));
      await loadRegisters(propertyId);
      if (resource === "owners") setOwnerName(""); else setVendorName("");
      setResult(resource === "owners" ? "Owner registered." : "Vendor registered.");
    } catch (e) { setError(e instanceof Error ? e.message : "Registration could not be confirmed."); }
    finally { setPosting(false); }
  }

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (!propertyId || posting || uncertain) return;
    setResult(null);
    setError(null);
    if (!hasPositiveAmount(amount)) { setError("Enter a positive INR amount with at most two decimal places."); return; }
    if (!accountingDate || !transactionDate) { setError("Both transaction and accounting dates are required."); return; }
    if (mode === "capital" && !ownerId) { setError("Select a registered property owner."); return; }
    if (mode === "capital" && !receiptVerified) { setError("You must personally verify the cash receipt or bank credit before posting."); return; }
    if (mode === "expense" && paymentType !== "VENDOR_BILL_UNPAID" && !receiptVerified) { setError("Confirm the cash or bank payment was made before posting a paid expense."); return; }
    if (mode === "expense" && (!description.trim() || !evidenceReference.trim())) {
      setError("Expense description and evidence reference are required."); return;
    }
    if (mode === "expense" && paymentType === "VENDOR_BILL_UNPAID" && (!vendorId || !invoice.trim())) {
      setError("Unpaid supplier bills require a registered vendor and invoice number."); return;
    }
    if (mode === "expense" && !nonCapitalConfirmed) {
      setError("You must confirm this is an operating expense, not a capital asset."); return;
    }
    if (mode === "capital" && method === "BANK_CONTRIBUTION" && !externalReference.trim()) {
      setError("Bank contributions require a transaction reference."); return;
    }
    if (!verificationNotes.trim() && mode === "capital") { setError("Enter verification notes."); return; }

    // Never generate a fresh idempotency key for an uncertain/retried posting.
    const key = postingKey ?? crypto.randomUUID();
    setPostingKey(key);
    setPosting(true);
    try {
      const body = mode === "capital" ? {
        ownerId, contributionMethod: method, amount, currency: "INR",
        transactionDate, accountingDate,
        externalReference: method === "BANK_CONTRIBUTION" ? externalReference.trim() : null,
        cashReceivedAcknowledged: method === "CASH_CONTRIBUTION" && receiptVerified,
        bankCreditVerified: method === "BANK_CONTRIBUTION" && receiptVerified,
        verificationNotes: verificationNotes.trim(),
      } : {
        vendorId: vendorId || null, expenseCategory: category, paymentType,
        description: description.trim(), vendorInvoiceNumber: invoice.trim() || null,
        evidenceReference: evidenceReference.trim(), expenseDate: transactionDate,
        accountingDate, amount, currency: "INR",
        nonCapitalExpenseConfirmed: nonCapitalConfirmed,
        classificationRationale: classificationRationale.trim() || "Verified operating expense; not a capital asset.",
      };
      const response = await fetch(api(propertyId, mode === "capital" ? "owner-capital-contributions" : "expenses"), {
        method: "POST",
        headers: { "Content-Type": "application/json", "Idempotency-Key": key },
        body: JSON.stringify(body),
      });
      if (response.status === 401) { router.replace("/login"); return; }
      if (!response.ok) {
        const msg = await extractFinanceErrorMessage(response, "Posting was not confirmed.");
        setUncertain(response.status >= 500 || response.status === 409);
        setError(msg + (response.status >= 500 || response.status === 409 ? " Check the ledger before any retry." : ""));
        return;
      }
      const posted = (await response.json()) as { id?: string };
      setResult(`Posted successfully${posted.id ? ` (record: ${posted.id})` : ""}. Verify it in Journal Entries.`);
      setPostingKey(null);
      setUncertain(false);
      setAmount("");
      setExternalReference("");
      setVerificationNotes("");
      setDescription("");
      setEvidenceReference("");
      setInvoice("");
      setNonCapitalConfirmed(false);
      setReceiptVerified(false);
      setClassificationRationale("");
    } catch {
      setUncertain(true);
      setError("Network/response failure: posting status is UNKNOWN. Verify the ledger before retrying; do not create a second entry.");
    } finally { setPosting(false); }
  }

  const fieldClass = "w-full rounded-lg border border-[#d8e1d7] bg-white px-3 py-2.5 text-sm text-[#223b2d] focus:outline-none focus:ring-2 focus:ring-[#698e76]";

  return (
    <main className="min-h-screen bg-[#f5f6f3] text-[#233b2e]">
      <header className="flex items-center justify-between border-b bg-white px-5 py-4">
        <div><Link href="/dashboard/finance" className="text-sm text-[#466952] hover:underline">← Finance overview</Link>
          <h1 className="font-serif text-2xl">Manual Financial Entry</h1></div>
        <StaffHeader />
      </header>
      <div className="mx-auto max-w-5xl space-y-5 px-4 py-6">
        <p className="text-sm text-[#55695d]">Authorized staff only. Entries are posted to the property ledger immediately, with an immutable audit trail. Confirm dates, evidence and classification before posting.</p>
        {error && <div role="alert" className="rounded-lg border border-red-300 bg-red-50 p-4 text-sm text-red-800">{error}</div>}
        {result && <div role="status" className="rounded-lg border border-green-200 bg-green-50 p-4 text-sm text-green-900">{result}</div>}
        {loading ? <p>Loading property records…</p> : !propertyId ? <p>Property not available.</p> : <>
          <div className="grid gap-4 md:grid-cols-2">
            <section className="rounded-xl border bg-white p-4">
              <h2 className="mb-3 font-semibold">Register property owner</h2>
              <div className="flex gap-2"><input aria-label="New owner name" className={fieldClass} value={ownerName} onChange={(e) => setOwnerName(e.target.value)} maxLength={150} placeholder="Owner name" /><button type="button" disabled={!ownerName.trim() || posting} onClick={() => void register("owners", ownerName)} className="rounded-lg bg-[#294638] px-4 text-sm text-white disabled:opacity-40">Add</button></div>
            </section>
            <section className="rounded-xl border bg-white p-4">
              <h2 className="mb-3 font-semibold">Register vendor</h2>
              <div className="flex gap-2"><input aria-label="New vendor name" className={fieldClass} value={vendorName} onChange={(e) => setVendorName(e.target.value)} maxLength={150} placeholder="Vendor name" /><button type="button" disabled={!vendorName.trim() || posting} onClick={() => void register("vendors", vendorName)} className="rounded-lg bg-[#294638] px-4 text-sm text-white disabled:opacity-40">Add</button></div>
            </section>
          </div>
          <section className="rounded-xl border bg-white p-5">
            <h2 className="mb-3 font-semibold">Post a financial transaction</h2>
            <div className="mb-5 flex gap-2">
              <button type="button" disabled={posting || uncertain} onClick={() => { setMode("capital"); clearPostingState(); }} className={`rounded-full px-4 py-2 text-sm ${mode === "capital" ? "bg-[#294638] text-white" : "border"}`}>Owner capital</button>
              <button type="button" disabled={posting || uncertain} onClick={() => { setMode("expense"); clearPostingState(); }} className={`rounded-full px-4 py-2 text-sm ${mode === "expense" ? "bg-[#294638] text-white" : "border"}`}>Operating expense</button>
            </div>
            <form onSubmit={(e) => void submit(e)} className="grid gap-4 md:grid-cols-2">
              {mode === "capital" ? <>
                <label className="space-y-1 text-sm">Property owner<select required className={fieldClass} value={ownerId} onChange={(e) => {setOwnerId(e.target.value); clearPostingState();}}><option value="">Select owner</option>{owners.map((o) => <option key={o.id} value={o.id}>{o.ownerName}</option>)}</select></label>
                <label className="space-y-1 text-sm">Contribution method<select className={fieldClass} value={method} onChange={(e) => {setMethod(e.target.value); setReceiptVerified(false); clearPostingState();}}><option value="CASH_CONTRIBUTION">Cash received</option><option value="BANK_CONTRIBUTION">Bank credited</option></select></label>
              </> : <>
                <label className="space-y-1 text-sm">Expense category<select className={fieldClass} value={category} onChange={(e) => {setCategory(e.target.value); clearPostingState();}}>{EXPENSE_CATEGORIES.map((v) => <option key={v} value={v}>{v.replaceAll("_", " ")}</option>)}</select></label>
                <label className="space-y-1 text-sm">Payment type<select className={fieldClass} value={paymentType} onChange={(e) => {setPaymentType(e.target.value); setReceiptVerified(false); clearPostingState();}}><option value="CASH_PAID">Cash paid</option><option value="BANK_PAID">Bank paid</option><option value="VENDOR_BILL_UNPAID">Vendor bill — unpaid</option></select></label>
                <label className="space-y-1 text-sm">Vendor (required for unpaid bills)<select className={fieldClass} value={vendorId} onChange={(e) => {setVendorId(e.target.value); clearPostingState();}}><option value="">No vendor</option>{vendors.map((v) => <option key={v.id} value={v.id}>{v.vendorName}</option>)}</select></label>
                <label className="space-y-1 text-sm">Vendor invoice number<input className={fieldClass} value={invoice} onChange={(e) => {setInvoice(e.target.value); clearPostingState();}} maxLength={128} /></label>
                <label className="space-y-1 text-sm md:col-span-2">Expense description<input required className={fieldClass} value={description} onChange={(e) => {setDescription(e.target.value); clearPostingState();}} maxLength={500} /></label>
                <label className="space-y-1 text-sm md:col-span-2">Receipt or evidence reference<input required className={fieldClass} value={evidenceReference} onChange={(e) => {setEvidenceReference(e.target.value); clearPostingState();}} maxLength={500} /></label>
                <label className="space-y-1 text-sm md:col-span-2">Classification notes<input className={fieldClass} value={classificationRationale} onChange={(e) => {setClassificationRationale(e.target.value); clearPostingState();}} maxLength={500} placeholder="Why is this operating expense rather than an asset?" /></label>
                <label className="flex items-start gap-2 text-sm md:col-span-2"><input type="checkbox" className="mt-1" checked={nonCapitalConfirmed} onChange={(e) => {setNonCapitalConfirmed(e.target.checked); clearPostingState();}} /><span>I have verified that this is an operating expense, not a capital purchase or owner contribution.</span></label>
              </>}
              {(mode === "capital" || paymentType !== "VENDOR_BILL_UNPAID") && (
                <label className="flex items-start gap-2 text-sm md:col-span-2">
                  <input type="checkbox" checked={receiptVerified} onChange={(e) => { setReceiptVerified(e.target.checked); clearPostingState(); }} className="mt-1" />
                  <span>{mode === "capital" ? method === "CASH_CONTRIBUTION" ? "I physically received and counted this cash." : "I independently verified this bank credit and its reference." : "I verified this cash/bank payment was actually made."}</span>
                </label>
              )}
              <label className="space-y-1 text-sm">Amount (INR)<input required inputMode="decimal" className={fieldClass} value={amount} onChange={(e) => {setAmount(e.target.value); clearPostingState();}} placeholder="2500.00" /></label>
              <label className="space-y-1 text-sm">Transaction date<input required type="date" className={fieldClass} value={transactionDate} onChange={(e) => {setTransactionDate(e.target.value); clearPostingState();}} /></label>
              <label className="space-y-1 text-sm">Accounting date<input required type="date" className={fieldClass} value={accountingDate} onChange={(e) => {setAccountingDate(e.target.value); clearPostingState();}} /></label>
              {mode === "capital" && <>
                <label className="space-y-1 text-sm">Bank reference (for bank contributions)<input className={fieldClass} value={externalReference} onChange={(e) => {setExternalReference(e.target.value); clearPostingState();}} maxLength={128} /></label>
                <label className="space-y-1 text-sm md:col-span-2">Verification notes<input required className={fieldClass} value={verificationNotes} onChange={(e) => {setVerificationNotes(e.target.value); clearPostingState();}} maxLength={500} /></label>
              </>}
              <div className="md:col-span-2 flex flex-wrap items-center gap-3 border-t pt-4">
                <button type="submit" disabled={posting || uncertain} className="rounded-lg bg-[#294638] px-6 py-3 text-sm font-semibold text-white disabled:opacity-40">{posting ? "Posting…" : mode === "capital" ? "Post owner capital" : "Post operating expense"}</button>
                <Link href="/dashboard/finance/journal-entries" className="text-sm text-[#315f42] underline">Verify in journal entries</Link>
                {uncertain && <button type="button" onClick={() => {setUncertain(false); setError("Use the same transaction details and idempotency key only after checking the ledger.");}} className="rounded-lg border border-amber-400 px-3 py-2 text-sm">I checked the ledger — enable retry</button>}
              </div>
            </form>
          </section>
          <p className="text-xs text-[#647569]">Financial posting is not a draft. The backend enforces property authorization, classification, accounting periods, duplicate references and idempotency. No refund or reversal is available here.</p>
        </>}
      </div>
    </main>
  );
}
