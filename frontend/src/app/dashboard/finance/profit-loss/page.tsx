"use client";

import { useEffect, useMemo, useRef, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { FinanceWorkspaceShell } from "@/components/finance/FinanceWorkspaceShell";
import {
  type FinanceErrorState,
  mapFinanceErrorResponse,
  resolveFinanceSessionPropertyId,
} from "@/lib/finance/client";
import {
  type DecimalAmount,
  type FinanceDashboardPreset,
  type FinanceProfitLossAccountLine,
  type FinanceProfitLossResponse,
  formatInrExact,
  formatIsoDateDisplay,
  isDecimalNegative,
  isZeroActivityProfitLoss,
  resolvePresetDateRange,
  validateCustomDateRange,
} from "@/lib/finance/reporting";

const PRESET_OPTIONS: { value: FinanceDashboardPreset; label: string }[] = [
  { value: "TODAY", label: "Today" },
  { value: "THIS_MONTH", label: "This Month" },
  { value: "LAST_MONTH", label: "Last Month" },
  { value: "CUSTOM", label: "Custom Range" },
];

export default function FinanceProfitLossPage() {
  const router = useRouter();

  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [resolvingProperty, setResolvingProperty] = useState(true);

  const initialRange = useMemo(() => resolvePresetDateRange("THIS_MONTH"), []);
  const [preset, setPreset] = useState<FinanceDashboardPreset>("THIS_MONTH");
  const [appliedRange, setAppliedRange] = useState(initialRange);
  const [customFrom, setCustomFrom] = useState(initialRange.from);
  const [customTo, setCustomTo] = useState(initialRange.to);
  const [filterValidationError, setFilterValidationError] = useState<
    string | null
  >(null);

  const [report, setReport] = useState<FinanceProfitLossResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [errorState, setErrorState] = useState<FinanceErrorState | null>(null);
  const [refreshNonce, setRefreshNonce] = useState(0);

  const requestSeqRef = useRef(0);
  const abortControllerRef = useRef<AbortController | null>(null);

  useEffect(() => {
    let active = true;
    async function initProperty() {
      const res = await resolveFinanceSessionPropertyId(() =>
        router.replace("/login")
      );
      if (!active) return;
      if (res.error) {
        setErrorState(res.error);
        setLoading(false);
      } else if (res.propertyId) {
        setPropertyId(res.propertyId);
      }
      setResolvingProperty(false);
    }
    void initProperty();
    return () => {
      active = false;
    };
  }, [router]);

  useEffect(() => {
    if (!propertyId) return;
    const targetPropertyId = propertyId;
    const range = appliedRange;

    abortControllerRef.current?.abort();
    const controller = new AbortController();
    abortControllerRef.current = controller;
    const seq = ++requestSeqRef.current;

    const params = new URLSearchParams({
      from: range.from,
      to: range.to,
    });

    (async () => {
      try {
        const res = await fetch(
          `/api/properties/${encodeURIComponent(
            targetPropertyId
          )}/finance/profit-loss?${params.toString()}`,
          { cache: "no-store", signal: controller.signal }
        );

        if (seq !== requestSeqRef.current) return;

        if (res.status === 401) {
          setReport(null);
          router.replace("/login");
          return;
        }
        if (!res.ok) {
          const mapped = await mapFinanceErrorResponse(
            res,
            `Failed to load Profit & Loss statement (${res.status}).`
          );
          if (seq !== requestSeqRef.current) return;
          setReport(null);
          setErrorState(mapped);
          setLoading(false);
          return;
        }

        const data = (await res.json()) as FinanceProfitLossResponse;
        if (seq !== requestSeqRef.current) return;

        setReport(data);
        setErrorState(null);
        setLoading(false);
      } catch (err) {
        if (controller.signal.aborted || seq !== requestSeqRef.current) return;
        setReport(null);
        setErrorState({
          kind: "network",
          message:
            err instanceof Error
              ? err.message
              : "Network error while loading Profit & Loss statement.",
        });
        setLoading(false);
      }
    })();

    return () => controller.abort();
  }, [propertyId, appliedRange, refreshNonce, router]);

  const handlePresetSelect = (nextPreset: FinanceDashboardPreset) => {
    setFilterValidationError(null);
    setPreset(nextPreset);
    if (nextPreset === "CUSTOM") {
      setCustomFrom(appliedRange.from);
      setCustomTo(appliedRange.to);
      return;
    }
    const nextRange = resolvePresetDateRange(
      nextPreset,
      new Date(),
      report?.metadata.propertyTimezone
    );
    setLoading(true);
    setErrorState(null);
    setAppliedRange(nextRange);
  };

  const handleApplyCustomRange = (event: React.FormEvent) => {
    event.preventDefault();
    const err = validateCustomDateRange(customFrom, customTo);
    if (err) {
      setFilterValidationError(err);
      return;
    }
    setFilterValidationError(null);
    setLoading(true);
    setErrorState(null);
    setAppliedRange({ from: customFrom.trim(), to: customTo.trim() });
  };

  const handleRefresh = () => {
    if (!propertyId) return;
    setLoading(true);
    setErrorState(null);
    setRefreshNonce((n) => n + 1);
  };

  const currency = report?.metadata.currency ?? "INR";
  const isZeroActivity = useMemo(
    () => (report ? isZeroActivityProfitLoss(report) : false),
    [report]
  );

  const subtitle = report ? (
    <>
      <span className="font-semibold text-[#294638]">
        {report.metadata.propertyName}
      </span>
      <span>Currency: {report.metadata.currency}</span>
      <span>Timezone: {report.metadata.propertyTimezone}</span>
      <span>
        Period:{" "}
        <strong>
          {formatIsoDateDisplay(report.metadata.from)} –{" "}
          {formatIsoDateDisplay(report.metadata.to)}
        </strong>
      </span>
    </>
  ) : undefined;

  return (
    <FinanceWorkspaceShell
      activeTab="profit-loss"
      title="Profit & Loss Statement"
      subtitle={subtitle}
      loading={loading}
      resolvingProperty={resolvingProperty}
      onRefresh={handleRefresh}
      errorState={errorState}
    >
      {/* Period Controls */}
      <section
        aria-label="Profit and loss reporting period controls"
        className="space-y-4 rounded-2xl border border-[#e4e8e0] bg-white p-4 sm:p-5"
      >
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex flex-wrap gap-2">
            {PRESET_OPTIONS.map((opt) => {
              const active = preset === opt.value;
              return (
                <button
                  key={opt.value}
                  type="button"
                  onClick={() => handlePresetSelect(opt.value)}
                  className={`rounded-full px-4 py-2 text-xs font-medium transition ${
                    active
                      ? "bg-[#294638] text-white"
                      : "border border-[#dce2d9] bg-white text-[#435448] hover:bg-[#f5f6f3]"
                  }`}
                >
                  {opt.label}
                </button>
              );
            })}
          </div>

          <p className="text-xs text-[#657469]">
            Accrual ledger statement ({currency}) • Click any account to trace
            journal entries
          </p>
        </div>

        {preset === "CUSTOM" && (
          <form
            onSubmit={handleApplyCustomRange}
            className="flex flex-wrap items-end gap-3 border-t border-[#eef1ec] pt-4"
          >
            <label className="flex flex-col gap-1 text-xs font-medium text-[#435448]">
              From
              <input
                type="date"
                value={customFrom}
                onChange={(e) => setCustomFrom(e.target.value)}
                className="rounded-lg border border-[#dce2d9] bg-white px-3 py-2 text-xs text-[#24382e]"
                required
              />
            </label>
            <label className="flex flex-col gap-1 text-xs font-medium text-[#435448]">
              To
              <input
                type="date"
                value={customTo}
                onChange={(e) => setCustomTo(e.target.value)}
                className="rounded-lg border border-[#dce2d9] bg-white px-3 py-2 text-xs text-[#24382e]"
                required
              />
            </label>
            <button
              type="submit"
              disabled={loading}
              className="rounded-full bg-[#294638] px-5 py-2 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
            >
              Apply Range
            </button>
          </form>
        )}

        {filterValidationError && (
          <p
            role="status"
            className="rounded-lg border border-[#ebd3ce] bg-[#fdf5f3] px-3 py-2 text-xs text-[#8b2c20]"
          >
            {filterValidationError}
          </p>
        )}
      </section>

      {/* Loading Skeleton */}
      {(loading || resolvingProperty) && (
        <section
          aria-label="Loading Profit and Loss"
          className="space-y-4"
        >
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-3">
            {Array.from({ length: 6 }).map((_, idx) => (
              <div
                key={idx}
                className="h-28 animate-pulse rounded-2xl border border-[#e6eae3] bg-white p-5"
              >
                <div className="h-3 w-28 rounded bg-[#e8ebe5]" />
                <div className="mt-4 h-7 w-36 rounded bg-[#edf0eb]" />
              </div>
            ))}
          </div>
          <div className="h-48 animate-pulse rounded-2xl border border-[#e6eae3] bg-white" />
        </section>
      )}

      {/* Loaded P&L Content */}
      {!loading && !resolvingProperty && report && (
        <>
          {isZeroActivity && (
            <div className="rounded-2xl border border-[#dce3d9] bg-white px-5 py-4 text-xs text-[#546259]">
              <strong>No posted P&amp;L activity in this period:</strong>{" "}
              {report.metadata.propertyName} has no revenue or expense postings
              between {formatIsoDateDisplay(report.metadata.from)} and{" "}
              {formatIsoDateDisplay(report.metadata.to)}.
            </div>
          )}

          {/* Headline Summary Cards */}
          <section className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-3">
            <SummaryCard
              label="Total Operating Revenue"
              amount={report.totalRevenue}
              currency={currency}
              note="Earned revenue net of contra-revenue discounts."
            />
            <SummaryCard
              label="Operating Expenses (Excl. Depreciation)"
              amount={report.operatingExpensesExcludingDepreciation}
              currency={currency}
              note="Posted operating expenses before depreciation."
            />
            <SummaryCard
              label="Operating Result Before Depreciation"
              amount={report.operatingResultBeforeDepreciation}
              currency={currency}
              note="Total operating revenue minus operating expenses."
              highlightNegative
            />
            <SummaryCard
              label="Depreciation Expense"
              amount={report.depreciationExpense}
              currency={currency}
              note="Non-cash fixed asset depreciation."
            />
            <SummaryCard
              label="Total Expenses"
              amount={report.totalExpenses}
              currency={currency}
              note="Operating expenses plus depreciation."
            />
            <SummaryCard
              label="Net Accounting Profit / (Loss)"
              amount={report.netAccountingProfit}
              currency={currency}
              note="Total revenue minus total expenses."
              highlightNegative
              emphasized
            />
          </section>

          {/* Revenue Accounts Table */}
          <AccountBreakdownSection
            title="Revenue Accounts"
            subtitle="Earned accommodation and other operating revenue (credit − debit)."
            accounts={report.revenueAccounts}
            subtotalLabel="Total Revenue"
            subtotalAmount={report.totalRevenue}
            currency={currency}
            from={report.metadata.from}
            to={report.metadata.to}
            emptyMessage="No revenue accounts configured or active for this period."
          />

          {/* Operating Expense Accounts Table */}
          <AccountBreakdownSection
            title="Operating Expense Accounts (Excl. Depreciation)"
            subtitle="Posted operating expenses by ledger account (debit − credit)."
            accounts={report.operatingExpenseAccounts}
            subtotalLabel="Operating Expenses Subtotal"
            subtotalAmount={report.operatingExpensesExcludingDepreciation}
            currency={currency}
            from={report.metadata.from}
            to={report.metadata.to}
            emptyMessage="No operating expense accounts configured or active for this period."
          />

          {/* Depreciation Breakdown Table */}
          <AccountBreakdownSection
            title="Depreciation Breakdown"
            subtitle="Non-cash depreciation accounts included in Total Expenses and Net Profit."
            accounts={report.depreciationAccounts}
            subtotalLabel="Total Depreciation Expense"
            subtotalAmount={report.depreciationExpense}
            currency={currency}
            from={report.metadata.from}
            to={report.metadata.to}
            emptyMessage="No depreciation accounts configured or active for this period."
          />
        </>
      )}
    </FinanceWorkspaceShell>
  );
}

function SummaryCard({
  label,
  amount,
  currency,
  note,
  highlightNegative = false,
  emphasized = false,
}: {
  label: string;
  amount: DecimalAmount;
  currency: string;
  note: string;
  highlightNegative?: boolean;
  emphasized?: boolean;
}) {
  const negative = isDecimalNegative(amount);
  return (
    <article
      className={`rounded-2xl border bg-white p-5 ${
        emphasized ? "border-[#b9c8bc] ring-1 ring-[#dfe6df]" : "border-[#e4e8e0]"
      }`}
    >
      <p className="text-xs font-medium text-[#5e6d63]">{label}</p>
      <p
        className={`mt-2 font-serif text-2xl tabular-nums ${
          highlightNegative && negative ? "text-[#9c3224]" : "text-[#24382e]"
        }`}
      >
        {formatInrExact(amount, currency)}
      </p>
      <p className="mt-2 text-[11px] leading-relaxed text-[#707e74]">{note}</p>
    </article>
  );
}

function AccountBreakdownSection({
  title,
  subtitle,
  accounts,
  subtotalLabel,
  subtotalAmount,
  currency,
  from,
  to,
  emptyMessage,
}: {
  title: string;
  subtitle: string;
  accounts: FinanceProfitLossAccountLine[];
  subtotalLabel: string;
  subtotalAmount: DecimalAmount;
  currency: string;
  from: string;
  to: string;
  emptyMessage: string;
}) {
  return (
    <section className="rounded-2xl border border-[#e4e8e0] bg-white p-5">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <div>
          <h2 className="font-serif text-xl text-[#24382e]">{title}</h2>
          <p className="text-xs text-[#657469]">{subtitle}</p>
        </div>
        <p className="text-sm font-semibold tabular-nums text-[#24382e]">
          {subtotalLabel}:{" "}
          <span
            className={
              isDecimalNegative(subtotalAmount) ? "text-[#9c3224]" : undefined
            }
          >
            {formatInrExact(subtotalAmount, currency)}
          </span>
        </p>
      </div>

      {accounts.length === 0 ? (
        <p className="mt-4 rounded-xl border border-[#eef1ec] bg-[#fafbf9] px-4 py-3 text-xs text-[#657469]">
          {emptyMessage}
        </p>
      ) : (
        <div className="mt-4 overflow-x-auto">
          <table className="w-full min-w-[540px] border-collapse text-left text-xs">
            <thead>
              <tr className="border-b border-[#e5e9e2] text-[11px] uppercase tracking-wider text-[#6e7c72]">
                <th className="py-2.5 pr-3 font-medium">Code</th>
                <th className="py-2.5 pr-3 font-medium">Account Name</th>
                <th className="py-2.5 pr-3 font-medium">Flags</th>
                <th className="py-2.5 pr-3 text-right font-medium">
                  Period Net
                </th>
                <th className="py-2.5 text-right font-medium">Trace</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#eef1ec]">
              {accounts.map((acct) => {
                const negative = isDecimalNegative(acct.netAmount);
                const journalHref = `/dashboard/finance/journal-entries?from=${encodeURIComponent(
                  from
                )}&to=${encodeURIComponent(to)}&accountCode=${encodeURIComponent(
                  acct.accountCode
                )}`;
                return (
                  <tr key={acct.accountId} className="hover:bg-[#f9faf7]">
                    <td className="py-3 pr-3 font-mono text-xs text-[#294638]">
                      {acct.accountCode}
                    </td>
                    <td className="py-3 pr-3 font-medium text-[#24382e]">
                      {acct.accountName}
                    </td>
                    <td className="py-3 pr-3">
                      <div className="flex flex-wrap gap-1">
                        {acct.contra && (
                          <span className="rounded-full bg-[#f5eee6] px-2 py-0.5 text-[10px] font-medium text-[#7c5324]">
                            Contra
                          </span>
                        )}
                        {!acct.active && (
                          <span className="rounded-full bg-[#eef1ec] px-2 py-0.5 text-[10px] font-medium text-[#5e6d63]">
                            Inactive historical
                          </span>
                        )}
                      </div>
                    </td>
                    <td
                      className={`py-3 pr-3 text-right font-medium tabular-nums ${
                        negative ? "text-[#9c3224]" : "text-[#24382e]"
                      }`}
                    >
                      {formatInrExact(acct.netAmount, currency)}
                    </td>
                    <td className="py-3 text-right">
                      <Link
                        href={journalHref}
                        className="inline-flex items-center rounded-full border border-[#dce2d9] px-3 py-1 text-[11px] font-medium text-[#294638] hover:bg-[#eaf0e9]"
                      >
                        View Journal
                      </Link>
                    </td>
                  </tr>
                );
              })}
            </tbody>
            <tfoot>
              <tr className="border-t border-[#d8dfd5] bg-[#fafbf9] font-semibold text-[#24382e]">
                <td colSpan={3} className="py-3 pr-3">
                  {subtotalLabel}
                </td>
                <td
                  className={`py-3 pr-3 text-right tabular-nums ${
                    isDecimalNegative(subtotalAmount)
                      ? "text-[#9c3224]"
                      : "text-[#24382e]"
                  }`}
                >
                  {formatInrExact(subtotalAmount, currency)}
                </td>
                <td />
              </tr>
            </tfoot>
          </table>
        </div>
      )}
    </section>
  );
}
