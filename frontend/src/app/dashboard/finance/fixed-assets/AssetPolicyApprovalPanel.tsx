"use client";

import { useState } from "react";
import { extractFinanceErrorMessage } from "@/lib/finance/client";

const CATEGORIES = [
  "FURNITURE_AND_FIXTURES", "BEDS_AND_MATTRESSES", "AIR_CONDITIONERS",
  "WASHING_MACHINES", "REFRIGERATORS", "KITCHEN_EQUIPMENT",
  "COMPUTERS_AND_IT", "OTHER_EQUIPMENT",
] as const;

const cls = "w-full rounded-lg border border-[#d5dfd6] bg-white px-3 py-2 text-sm";

type Props = { propertyId: string; onApproved: () => Promise<void> };

export function AssetPolicyApprovalPanel({ propertyId, onApproved }: Props) {
  const [open, setOpen] = useState(false);
  const [approving, setApproving] = useState(false);
  const [capitalizationThresholdAmount, setCapitalizationThresholdAmount] = useState("");
  const [capitalizationRuleSummary, setCapitalizationRuleSummary] = useState("");
  const [repairsVsCapitalPolicy, setRepairsVsCapitalPolicy] = useState("");
  const [inServiceDatePolicy, setInServiceDatePolicy] = useState("");
  const [salvageValuePolicy, setSalvageValuePolicy] = useState("");
  const [supportingPolicyReference, setSupportingPolicyReference] = useState("");
  const [effectiveDate, setEffectiveDate] = useState("");
  const [taxBasisStatus, setTaxBasisStatus] = useState("UNVERIFIED");
  const [capitalizationStatus, setCapitalizationStatus] = useState("UNVERIFIED");
  const [confirmed, setConfirmed] = useState(false);
  const [lives, setLives] = useState<Record<string, string>>({});
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);
  const [uncertain, setUncertain] = useState(false);
  const [postingKey, setPostingKey] = useState<string | null>(null);

  function edited() {
    if (!uncertain) setPostingKey(null);
    setSuccess(null);
  }

  async function approve(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (approving || uncertain) return;
    setError(null);
    setSuccess(null);
    if (!confirmed || capitalizationStatus !== "APPROVED" ||
        taxBasisStatus !== "GROSS_CAPITALIZATION_APPROVED") {
      setError("You must explicitly approve capitalization and verified tax basis before creating a posting-enabled policy.");
      return;
    }
    if (!/^(?:0|[1-9]\d{0,11})(?:\.\d{1,2})?$/.test(capitalizationThresholdAmount)) {
      setError("Enter a nonnegative INR capitalization threshold with at most two decimals.");
      return;
    }
    const usefulLives: Record<string, number> = {};
    for (const category of CATEGORIES) {
      const raw = lives[category] ?? "";
      if (!/^[1-9]\d{0,3}$/.test(raw) || Number(raw) > 1200) {
        setError(`Enter a reasonable positive useful life (1–1200 months) for ${category}.`);
        return;
      }
      usefulLives[category] = Number(raw);
    }
    if (!capitalizationRuleSummary.trim() || !repairsVsCapitalPolicy.trim() ||
        !inServiceDatePolicy.trim() || !salvageValuePolicy.trim() ||
        !supportingPolicyReference.trim() || !effectiveDate) {
      setError("Complete all accounting-policy fields and supporting evidence reference.");
      return;
    }
    const key = postingKey ?? crypto.randomUUID();
    setPostingKey(key);
    setApproving(true);
    try {
      const response = await fetch(
        `/api/properties/${encodeURIComponent(propertyId)}/asset-policies`,
        {
          method: "POST",
          headers: { "Content-Type": "application/json", "Idempotency-Key": key },
          body: JSON.stringify({
            capitalizationStatus,
            taxBasisStatus,
            capitalizationThresholdAmount,
            capitalizationRuleSummary: capitalizationRuleSummary.trim(),
            repairsVsCapitalPolicy: repairsVsCapitalPolicy.trim(),
            inServiceDatePolicy: inServiceDatePolicy.trim(),
            salvageValuePolicy: salvageValuePolicy.trim(),
            defaultDepreciationMethod: "STRAIGHT_LINE",
            categoryUsefulLivesMonths: usefulLives,
            supportingPolicyReference: supportingPolicyReference.trim(),
            effectiveDate,
          }),
        }
      );
      if (!response.ok) {
        const message = await extractFinanceErrorMessage(response, "Asset policy approval failed.");
        setUncertain(response.status >= 500 || response.status === 409);
        setError(message + (response.status >= 500 || response.status === 409 ?
          " Check existing policies before retrying; the same posting key will be retained." : ""));
        return;
      }
      const data = (await response.json()) as { policyVersion?: number };
      setSuccess(`Policy version ${data.policyVersion ?? "new"} recorded. Review the capital asset posting gate before proceeding.`);
      setPostingKey(null);
      setUncertain(false);
      setConfirmed(false);
      await onApproved();
    } catch {
      setUncertain(true);
      setError("Approval outcome is unknown after a network failure. Check the policies list before retrying.");
    } finally {
      setApproving(false);
    }
  }

  return (
    <section className="space-y-4 rounded-xl border bg-white p-5">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div>
          <h2 className="font-semibold">Capitalization policy approval</h2>
          <p className="text-xs text-[#647468]">Only authorized finance owners should approve accounting treatment; review local tax registration and useful lives before posting assets.</p>
        </div>
        <button type="button" onClick={() => setOpen((was) => !was)} className="rounded-lg border px-4 py-2 text-sm">{open ? "Hide" : "Review and approve policy"}</button>
      </div>
      {open && <>
        {error && <p role="alert" className="rounded-lg border border-red-300 p-3 text-sm text-red-800">{error}</p>}
        {success && <p role="status" className="text-sm text-green-800">{success}</p>}
        <form onSubmit={(e) => void approve(e)} className="grid gap-4 md:grid-cols-2">
          <label className="space-y-1 text-sm">Capitalization decision
            <select className={cls} value={capitalizationStatus} onChange={(e) => { setCapitalizationStatus(e.target.value); edited(); }}>
              <option value="UNVERIFIED">Unverified — block asset posting</option>
              <option value="APPROVED">Approved by authorized finance owner</option>
            </select>
          </label>
          <label className="space-y-1 text-sm">Gross tax-basis treatment
            <select className={cls} value={taxBasisStatus} onChange={(e) => { setTaxBasisStatus(e.target.value); edited(); }}>
              <option value="UNVERIFIED">Unverified — block asset posting</option>
              <option value="INPUT_TAX_SPLIT_REQUIRED">Input tax credit split required — block</option>
              <option value="GROSS_CAPITALIZATION_APPROVED">Verified gross capitalization (only where allowed)</option>
            </select>
          </label>
          <label className="space-y-1 text-sm">Capitalization threshold (INR)
            <input required className={cls} inputMode="decimal" value={capitalizationThresholdAmount} onChange={(e) => { setCapitalizationThresholdAmount(e.target.value); edited(); }} />
          </label>
          <label className="space-y-1 text-sm">Effective date
            <input required className={cls} type="date" value={effectiveDate} onChange={(e) => { setEffectiveDate(e.target.value); edited(); }} />
          </label>
          {([
            ["Capitalization rule and threshold rationale", capitalizationRuleSummary, setCapitalizationRuleSummary],
            ["Repairs versus capital purchases policy", repairsVsCapitalPolicy, setRepairsVsCapitalPolicy],
            ["In-service date convention", inServiceDatePolicy, setInServiceDatePolicy],
            ["Salvage value convention", salvageValuePolicy, setSalvageValuePolicy],
          ] as const).map(([label, value, setter]) => (
            <label key={label} className="space-y-1 text-sm md:col-span-2">{label}
              <textarea required rows={2} maxLength={2000} className={cls} value={value} onChange={(e) => { setter(e.target.value); edited(); }} />
            </label>
          ))}
          <label className="space-y-1 text-sm md:col-span-2">Approved policy / accountant supporting reference
            <input required maxLength={255} className={cls} value={supportingPolicyReference} onChange={(e) => { setSupportingPolicyReference(e.target.value); edited(); }} />
          </label>
          <h3 className="text-sm font-semibold md:col-span-2">Useful life, months — individually approved for each category</h3>
          {CATEGORIES.map((category) => (
            <label key={category} className="space-y-1 text-sm">{category.replaceAll("_", " ")}
              <input required className={cls} inputMode="numeric" type="number" min={1} max={1200} step={1} value={lives[category] ?? ""} onChange={(e) => { setLives((values) => ({ ...values, [category]: e.target.value })); edited(); }} />
            </label>
          ))}
          <label className="flex items-start gap-2 text-sm md:col-span-2">
            <input type="checkbox" className="mt-1" checked={confirmed} onChange={(e) => { setConfirmed(e.target.checked); edited(); }} />
            <span>I reviewed the property&apos;s current tax status, accounting policies, supporting evidence and useful lives. I am authorized to approve the stated capitalization treatment. No input tax credit split is required for this gross-capitalization method.</span>
          </label>
          <div className="flex flex-wrap gap-3 border-t pt-4 md:col-span-2">
            <button type="submit" disabled={!confirmed || approving || uncertain || capitalizationStatus !== "APPROVED" || taxBasisStatus !== "GROSS_CAPITALIZATION_APPROVED"} className="rounded-lg bg-[#294638] px-5 py-3 text-sm font-semibold text-white disabled:opacity-40">{approving ? "Recording policy…" : "Approve accounting policy"}</button>
            {uncertain && <button type="button" className="rounded-lg border border-amber-500 px-3 py-2 text-sm" onClick={() => { setUncertain(false); setError("Retry only after checking the policy version. The same Idempotency-Key is retained."); }}>I checked policy history — enable retry</button>}
          </div>
        </form>
      </>}
    </section>
  );
}
