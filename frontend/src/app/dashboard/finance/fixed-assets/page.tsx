"use client";

import Link from "next/link";
import { useCallback, useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import { extractFinanceErrorMessage, resolveFinanceSessionPropertyId } from "@/lib/finance/client";
import { AssetPolicyApprovalPanel } from "./AssetPolicyApprovalPanel";

const CATEGORIES = [
  "FURNITURE_AND_FIXTURES", "BEDS_AND_MATTRESSES", "AIR_CONDITIONERS",
  "WASHING_MACHINES", "REFRIGERATORS", "KITCHEN_EQUIPMENT",
  "COMPUTERS_AND_IT", "OTHER_EQUIPMENT",
] as const;

type Policy = {
  id: string;
  policyVersion: number;
  capitalizationStatus: string;
  taxBasisStatus: string;
  effectiveDate: string;
  capitalizationThresholdAmount: string | number | null;
  defaultDepreciationMethod: string;
  categoryUsefulLivesMonths: Record<string, number>;
};

type FixedAsset = {
  id: string;
  assetCode: string;
  assetName: string;
  assetCategory: string;
  acquisitionCost: string | number;
  acquisitionDate: string;
  status: string;
  journalEntryId: string;
};

type Vendor = { id: string; vendorName: string };

function todayInPropertyTimezone(): string {
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: "Asia/Kolkata", day: "2-digit", month: "2-digit", year: "numeric",
  }).formatToParts(new Date());
  const get = (type: string) => parts.find((p) => p.type === type)?.value ?? "";
  return `${get("year")}-${get("month")}-${get("day")}`;
}

function validMoney(input: string, allowZero: boolean): boolean {
  if (!/^(?:0|[1-9]\d{0,11})(?:\.\d{1,2})?$/.test(input)) return false;
  return allowZero ? Number(input) >= 0 : Number(input) > 0;
}

const inputClass = "w-full rounded-lg border border-[#d5dfd6] bg-white px-3 py-2.5 text-sm focus:outline-none focus:ring-2 focus:ring-[#5e876b]";

export default function FixedAssetEntryPage() {
  const router = useRouter();
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [policies, setPolicies] = useState<Policy[]>([]);
  const [assets, setAssets] = useState<FixedAsset[]>([]);
  const [vendors, setVendors] = useState<Vendor[]>([]);
  const [loading, setLoading] = useState(true);
  const [posting, setPosting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [uncertain, setUncertain] = useState(false);
  const [postingKey, setPostingKey] = useState<string | null>(null);

  const [assetName, setAssetName] = useState("");
  const [assetCategory, setAssetCategory] = useState<string>(CATEGORIES[0]);
  const [description, setDescription] = useState("");
  const [acquisitionMethod, setAcquisitionMethod] = useState("CASH_PURCHASE");
  const [acquisitionDate, setAcquisitionDate] = useState(todayInPropertyTimezone);
  const [inServiceDate, setInServiceDate] = useState(todayInPropertyTimezone);
  const [accountingDate, setAccountingDate] = useState(todayInPropertyTimezone);
  const [acquisitionCost, setAcquisitionCost] = useState("");
  const [salvageValue, setSalvageValue] = useState("0.00");
  const [vendorId, setVendorId] = useState("");
  const [locationLabel, setLocationLabel] = useState("");
  const [externalReference, setExternalReference] = useState("");
  const [evidenceReference, setEvidenceReference] = useState("");
  const [verificationNotes, setVerificationNotes] = useState("");
  const [verified, setVerified] = useState(false);

  const load = useCallback(async (id: string) => {
    const root = `/api/properties/${encodeURIComponent(id)}`;
    const [p, a, v] = await Promise.all([
      fetch(`${root}/asset-policies`, { cache: "no-store" }),
      fetch(`${root}/fixed-assets`, { cache: "no-store" }),
      fetch(`${root}/vendors`, { cache: "no-store" }),
    ]);
    if ([p, a, v].some((res) => res.status === 401)) {
      router.replace("/login");
      return;
    }
    if (!p.ok || !a.ok || !v.ok) {
      throw new Error("The property asset registry or policies cannot be loaded. Verify permissions.");
    }
    const [policyData, assetData, vendorData] = await Promise.all([p.json(), a.json(), v.json()]);
    setPolicies(Array.isArray(policyData) ? policyData : []);
    setAssets(Array.isArray(assetData) ? assetData : []);
    setVendors(Array.isArray(vendorData) ? vendorData : []);
  }, [router]);

  useEffect(() => {
    let active = true;
    (async () => {
      const context = await resolveFinanceSessionPropertyId(() => router.replace("/login"));
      if (!active) return;
      if (!context.propertyId) {
        setError(context.error?.message ?? "Cannot resolve property.");
        setLoading(false);
        return;
      }
      setPropertyId(context.propertyId);
      try {
        await load(context.propertyId);
      } catch (e) {
        if (active) setError(e instanceof Error ? e.message : "Cannot load fixed assets.");
      } finally {
        if (active) setLoading(false);
      }
    })();
    return () => { active = false; };
  }, [load, router]);

  function edit() {
    if (!uncertain) {
      setPostingKey(null);
      setError(null);
    }
    setSuccess(null);
  }

  // The effective-date rules are enforced again by the backend. Never override the policy
  // with client-computed defaults or silently manufacture an accounting approval.
  const applicablePolicy = policies
    .filter((p) => p.effectiveDate <= accountingDate)
    .sort((a, b) => b.policyVersion - a.policyVersion)[0];
  const approved = applicablePolicy?.capitalizationStatus === "APPROVED" &&
    applicablePolicy.taxBasisStatus === "GROSS_CAPITALIZATION_APPROVED" &&
    applicablePolicy.defaultDepreciationMethod === "STRAIGHT_LINE";
  const usefulLife = applicablePolicy?.categoryUsefulLivesMonths?.[assetCategory];

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (posting || uncertain || !propertyId) return;
    setError(null);
    setSuccess(null);
    if (!approved || !usefulLife) {
      setError("An approved, applicable capitalization and gross tax-basis policy with a valid useful life is required.");
      return;
    }
    if (!validMoney(acquisitionCost, false) || !validMoney(salvageValue, true) ||
        Number(salvageValue) >= Number(acquisitionCost)) {
      setError("Use a positive acquisition cost and nonnegative salvage amount smaller than cost, with up to two decimal places.");
      return;
    }
    if (!acquisitionDate || !accountingDate || !inServiceDate ||
        inServiceDate < acquisitionDate || acquisitionDate > todayInPropertyTimezone() ||
        accountingDate > todayInPropertyTimezone()) {
      setError("Dates are invalid: service date cannot precede acquisition, and posting dates cannot be in the future.");
      return;
    }
    if (!assetName.trim() || !description.trim() || !evidenceReference.trim() ||
        !verificationNotes.trim() || !verified) {
      setError("Complete asset details, evidence and payment verification before posting.");
      return;
    }
    if (acquisitionMethod === "BANK_PURCHASE" && !externalReference.trim()) {
      setError("Bank purchases require the verified UTR or transaction reference.");
      return;
    }

    const key = postingKey ?? crypto.randomUUID();
    setPostingKey(key);
    setPosting(true);
    try {
      const body = {
        assetName: assetName.trim(),
        assetCategory,
        description: description.trim(),
        acquisitionMethod,
        acquisitionDate,
        inServiceDate,
        accountingDate,
        acquisitionCost,
        salvageValue,
        usefulLifeMonths: usefulLife,
        depreciationMethod: applicablePolicy.defaultDepreciationMethod,
        currency: "INR",
        vendorId: vendorId || null,
        locationLabel: locationLabel.trim() || null,
        externalReference: externalReference.trim() || null,
        evidenceReference: evidenceReference.trim(),
        cashDisbursementAcknowledged: acquisitionMethod === "CASH_PURCHASE" && verified,
        bankDebitVerified: acquisitionMethod === "BANK_PURCHASE" && verified,
        verificationNotes: verificationNotes.trim(),
      };
      const response = await fetch(
        `/api/properties/${encodeURIComponent(propertyId)}/fixed-assets`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json", "Idempotency-Key": key },
          body: JSON.stringify(body),
        }
      );
      if (response.status === 401) { router.replace("/login"); return; }
      if (!response.ok) {
        const message = await extractFinanceErrorMessage(response, "Asset posting was not confirmed.");
        if (response.status >= 500 || response.status === 409) {
          setUncertain(true);
          setError(`${message} Posting status may be uncertain: verify the asset register and ledger before retrying.`);
        } else {
          setError(message);
        }
        return;
      }
      const saved = (await response.json()) as FixedAsset;
      setPostingKey(null);
      setUncertain(false);
      setSuccess(`Asset ${saved.assetCode ?? saved.id} was posted. Verify its journal entry.`);
      setVerified(false);
      setAssetName("");
      setDescription("");
      setAcquisitionCost("");
      setEvidenceReference("");
      setVerificationNotes("");
      setExternalReference("");
      await load(propertyId);
    } catch {
      setUncertain(true);
      setError("Network failure: posting status is UNKNOWN. Check the asset register and journal before retrying.");
    } finally {
      setPosting(false);
    }
  }

  return (
    <main className="min-h-screen bg-[#f5f6f3] text-[#263d2e]">
      <header className="flex flex-wrap items-center justify-between gap-4 border-b bg-white px-5 py-4">
        <div>
          <Link href="/dashboard/finance" className="text-sm text-[#486b56] hover:underline">← Finance overview</Link>
          <h1 className="font-serif text-2xl">Fixed Assets</h1>
        </div>
        <StaffHeader />
      </header>
      <div className="mx-auto max-w-5xl space-y-5 p-5">
        <p className="text-sm text-[#586a5b]">Capital purchases must never be treated as operating expenses. Posting creates a financial journal and immutable audit event. An authorized accounting policy must already exist.</p>
        {error && <p role="alert" className="rounded-lg border border-red-300 bg-red-50 p-4 text-sm text-red-800">{error}</p>}
        {success && <p role="status" className="rounded-lg border border-green-300 bg-green-50 p-4 text-sm text-green-900">{success}</p>}
        {loading ? <p>Loading the asset register…</p> : !propertyId ? <p>Property unavailable.</p> : <>
          <section className="rounded-xl border bg-white p-5">
            <h2 className="mb-2 font-semibold">Accounting policy gate</h2>
            {approved ? (
              <p className="text-sm text-green-800">Applicable policy #{applicablePolicy.policyVersion} is approved for {accountingDate}. Depreciation: {applicablePolicy.defaultDepreciationMethod}. Useful life for selected category: {usefulLife ?? "not configured"} months.</p>
            ) : (
              <p role="status" className="text-sm text-amber-800">Posting blocked. An approved asset capitalization policy and verified gross tax basis must be configured by authorized finance staff. The PMS cannot automatically approve tax treatment.</p>
            )}
          </section>
          <AssetPolicyApprovalPanel propertyId={propertyId} onApproved={() => load(propertyId)} />
          <form className="grid gap-4 rounded-xl border bg-white p-5 md:grid-cols-2" onSubmit={(e) => void submit(e)}>
            <h2 className="font-semibold md:col-span-2">Record acquisition</h2>
            <label className="space-y-1 text-sm">Asset name<input required maxLength={150} className={inputClass} value={assetName} onChange={(e) => { setAssetName(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">Asset category<select className={inputClass} value={assetCategory} onChange={(e) => { setAssetCategory(e.target.value); edit(); }}>{CATEGORIES.map((category) => <option key={category} value={category}>{category.replaceAll("_", " ")}</option>)}</select></label>
            <label className="space-y-1 text-sm md:col-span-2">Description<input required maxLength={2000} className={inputClass} value={description} onChange={(e) => { setDescription(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">Acquisition method<select className={inputClass} value={acquisitionMethod} onChange={(e) => { setAcquisitionMethod(e.target.value); setVerified(false); edit(); }}><option value="CASH_PURCHASE">Cash paid</option><option value="BANK_PURCHASE">Bank paid</option></select></label>
            <label className="space-y-1 text-sm">Vendor (optional)<select className={inputClass} value={vendorId} onChange={(e) => { setVendorId(e.target.value); edit(); }}><option value="">Not specified</option>{vendors.map((v) => <option key={v.id} value={v.id}>{v.vendorName}</option>)}</select></label>
            <label className="space-y-1 text-sm">Acquisition cost (INR)<input inputMode="decimal" required className={inputClass} value={acquisitionCost} onChange={(e) => { setAcquisitionCost(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">Salvage value (INR)<input inputMode="decimal" required className={inputClass} value={salvageValue} onChange={(e) => { setSalvageValue(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">Acquisition date<input type="date" required className={inputClass} value={acquisitionDate} onChange={(e) => { setAcquisitionDate(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">In-service date<input type="date" required className={inputClass} value={inServiceDate} onChange={(e) => { setInServiceDate(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">Accounting date<input type="date" required className={inputClass} value={accountingDate} onChange={(e) => { setAccountingDate(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">Location / room label<input maxLength={120} className={inputClass} value={locationLabel} onChange={(e) => { setLocationLabel(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">Bank reference (required for bank purchase)<input maxLength={128} className={inputClass} value={externalReference} onChange={(e) => { setExternalReference(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm">Invoice / receipt evidence reference<input required maxLength={255} className={inputClass} value={evidenceReference} onChange={(e) => { setEvidenceReference(e.target.value); edit(); }} /></label>
            <label className="space-y-1 text-sm md:col-span-2">Verification notes<input required maxLength={500} className={inputClass} value={verificationNotes} onChange={(e) => { setVerificationNotes(e.target.value); edit(); }} /></label>
            <label className="flex items-start gap-2 text-sm md:col-span-2"><input type="checkbox" className="mt-1" checked={verified} onChange={(e) => { setVerified(e.target.checked); edit(); }} /><span>{acquisitionMethod === "CASH_PURCHASE" ? "I personally verified that cash was disbursed for this capital purchase." : "I independently verified the bank debit and transaction reference for this capital purchase."}</span></label>
            <div className="flex flex-wrap gap-3 border-t pt-4 md:col-span-2">
              <button type="submit" disabled={!approved || !usefulLife || !verified || posting || uncertain} className="rounded-lg bg-[#294638] px-5 py-3 text-sm font-semibold text-white disabled:opacity-40">{posting ? "Posting…" : "Post fixed asset"}</button>
              <Link href="/dashboard/finance/journal-entries" className="self-center text-sm underline">Verify journal</Link>
              {uncertain && <button type="button" className="rounded-lg border border-amber-500 px-3 py-2 text-sm" onClick={() => { setUncertain(false); setError("Only retry after verifying the asset register. The same idempotency key will be reused."); }}>I checked the asset register — allow retry</button>}
            </div>
          </form>
          <section className="rounded-xl border bg-white p-5">
            <h2 className="mb-3 font-semibold">Property asset register ({assets.length})</h2>
            {!assets.length ? <p className="text-sm text-[#607266]">No fixed assets recorded for this property.</p> : <ul className="divide-y text-sm">{assets.map((asset) => <li key={asset.id} className="flex flex-wrap justify-between gap-2 py-3"><span><strong>{asset.assetCode}</strong> — {asset.assetName}<span className="block text-xs text-[#607266]">{asset.assetCategory.replaceAll("_", " ")} · {asset.acquisitionDate}</span></span><span>₹{asset.acquisitionCost} · {asset.status}</span></li>)}</ul>}
          </section>
        </>}
      </div>
    </main>
  );
}
