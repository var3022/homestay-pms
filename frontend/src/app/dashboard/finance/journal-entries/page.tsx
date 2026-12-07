"use client";

import {
  Suspense,
  useEffect,
  useMemo,
  useRef,
  useState,
} from "react";
import { useRouter, useSearchParams } from "next/navigation";
import { FinanceWorkspaceShell } from "@/components/finance/FinanceWorkspaceShell";
import {
  type FinanceErrorState,
  mapFinanceErrorResponse,
  resolveFinanceSessionPropertyId,
} from "@/lib/finance/client";
import {
  DEFAULT_JOURNAL_PAGE_SIZE,
  type FinanceDashboardPreset,
  type FinanceJournalEntriesResponse,
  type FinanceJournalEntryItem,
  JOURNAL_PAGE_SIZE_OPTIONS,
  describeJournalPagination,
  formatInrExact,
  formatIsoDateDisplay,
  isDecimalZero,
  isValidIsoDate,
  resolvePresetDateRange,
  validateCustomDateRange,
  validateJournalPagination,
} from "@/lib/finance/reporting";

const PRESET_OPTIONS: { value: FinanceDashboardPreset; label: string }[] = [
  { value: "TODAY", label: "Today" },
  { value: "THIS_MONTH", label: "This Month" },
  { value: "LAST_MONTH", label: "Last Month" },
  { value: "CUSTOM", label: "Custom Range" },
];

interface JournalQueryState {
  from: string;
  to: string;
  accountCode: string;
  page: number;
  size: number;
}

function JournalEntriesContent() {
  const router = useRouter();
  const searchParams = useSearchParams();

  const appliedQuery = useMemo<JournalQueryState>(() => {
    const defaultRange = resolvePresetDateRange("THIS_MONTH");
    const qFrom = searchParams.get("from")?.trim() ?? "";
    const qTo = searchParams.get("to")?.trim() ?? "";
    const validRange =
      isValidIsoDate(qFrom) && isValidIsoDate(qTo) && qFrom <= qTo
        ? { from: qFrom, to: qTo }
        : defaultRange;
    const qAcct = searchParams.get("accountCode")?.trim() ?? "";
    const pag = validateJournalPagination(
      searchParams.get("page"),
      searchParams.get("size")
    );
    return {
      from: validRange.from,
      to: validRange.to,
      accountCode: qAcct,
      page: pag.page ?? 0,
      size: pag.size ?? DEFAULT_JOURNAL_PAGE_SIZE,
    };
  }, [searchParams]);

  const hasInitialRangeParams = Boolean(
    searchParams.get("from")?.trim() || searchParams.get("to")?.trim()
  );

  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [resolvingProperty, setResolvingProperty] = useState(true);

  const [preset, setPreset] = useState<FinanceDashboardPreset>(
    hasInitialRangeParams ? "CUSTOM" : "THIS_MONTH"
  );
  const [draftFrom, setDraftFrom] = useState(appliedQuery.from);
  const [draftTo, setDraftTo] = useState(appliedQuery.to);
  const [draftAccountCode, setDraftAccountCode] = useState(
    appliedQuery.accountCode
  );
  const [filterValidationError, setFilterValidationError] = useState<
    string | null
  >(null);

  const [report, setReport] = useState<FinanceJournalEntriesResponse | null>(
    null
  );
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
    const query = appliedQuery;

    abortControllerRef.current?.abort();
    const controller = new AbortController();
    abortControllerRef.current = controller;
    const seq = ++requestSeqRef.current;

    const params = new URLSearchParams({
      from: query.from,
      to: query.to,
      page: String(query.page),
      size: String(query.size),
    });
    if (query.accountCode.trim()) {
      params.set("accountCode", query.accountCode.trim());
    }

    (async () => {
      try {
        const res = await fetch(
          `/api/properties/${encodeURIComponent(
            targetPropertyId
          )}/finance/journal-entries?${params.toString()}`,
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
            `Failed to load journal entries (${res.status}).`
          );
          if (seq !== requestSeqRef.current) return;
          setReport(null);
          setErrorState(mapped);
          setLoading(false);
          return;
        }

        const data = (await res.json()) as FinanceJournalEntriesResponse;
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
              : "Network error while loading journal entries.",
        });
        setLoading(false);
      }
    })();

    return () => controller.abort();
  }, [propertyId, appliedQuery, refreshNonce, router]);

  const navigateWithQuery = (next: JournalQueryState) => {
    const params = new URLSearchParams({
      from: next.from,
      to: next.to,
      page: String(next.page),
      size: String(next.size),
    });
    if (next.accountCode.trim()) {
      params.set("accountCode", next.accountCode.trim());
    }
    setLoading(true);
    setErrorState(null);
    router.push(`/dashboard/finance/journal-entries?${params.toString()}`);
  };

  const handlePresetSelect = (nextPreset: FinanceDashboardPreset) => {
    setFilterValidationError(null);
    setPreset(nextPreset);
    if (nextPreset === "CUSTOM") {
      setDraftFrom(appliedQuery.from);
      setDraftTo(appliedQuery.to);
      return;
    }
    const nextRange = resolvePresetDateRange(
      nextPreset,
      new Date(),
      report?.metadata.propertyTimezone
    );
    setDraftFrom(nextRange.from);
    setDraftTo(nextRange.to);
    navigateWithQuery({
      ...appliedQuery,
      from: nextRange.from,
      to: nextRange.to,
      page: 0,
    });
  };

  const handleApplyFilters = (event: React.FormEvent) => {
    event.preventDefault();
    const fromVal = preset === "CUSTOM" ? draftFrom : appliedQuery.from;
    const toVal = preset === "CUSTOM" ? draftTo : appliedQuery.to;
    const err = validateCustomDateRange(fromVal, toVal);
    if (err) {
      setFilterValidationError(err);
      return;
    }
    setFilterValidationError(null);
    navigateWithQuery({
      ...appliedQuery,
      from: fromVal.trim(),
      to: toVal.trim(),
      accountCode: draftAccountCode.trim(),
      page: 0,
    });
  };

  const handleClearAccountFilter = () => {
    setDraftAccountCode("");
    setFilterValidationError(null);
    navigateWithQuery({
      ...appliedQuery,
      accountCode: "",
      page: 0,
    });
  };

  const handlePageSizeChange = (nextSize: number) => {
    navigateWithQuery({
      ...appliedQuery,
      size: nextSize,
      page: 0,
    });
  };

  const handlePageChange = (nextPage: number) => {
    navigateWithQuery({
      ...appliedQuery,
      page: Math.max(0, nextPage),
    });
  };

  const handleRefresh = () => {
    if (!propertyId) return;
    setLoading(true);
    setErrorState(null);
    setRefreshNonce((n) => n + 1);
  };

  const currency = report?.metadata.currency ?? "INR";
  const paginationDisplay = report
    ? describeJournalPagination(
        report.page,
        report.totalPages,
        report.totalElements
      )
    : null;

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
      {report.metadata.accountCode && (
        <span className="rounded-full bg-[#eaf0e9] px-2.5 py-0.5 font-medium text-[#294638]">
          Account Filter: {report.metadata.accountCode}
        </span>
      )}
    </>
  ) : undefined;

  return (
    <FinanceWorkspaceShell
      activeTab="journal-entries"
      title="General Ledger Journal Entries"
      subtitle={subtitle}
      loading={loading}
      resolvingProperty={resolvingProperty}
      onRefresh={handleRefresh}
      errorState={errorState}
    >
      {/* Filters */}
      <section
        aria-label="Journal drill-down filters"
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

          <label className="flex items-center gap-2 text-xs font-medium text-[#435448]">
            Page size
            <select
              value={appliedQuery.size}
              onChange={(e) => handlePageSizeChange(Number(e.target.value))}
              aria-label="Page size"
              className="rounded-lg border border-[#dce2d9] bg-white px-2.5 py-1.5 text-xs text-[#24382e]"
            >
              {JOURNAL_PAGE_SIZE_OPTIONS.map((opt) => (
                <option key={opt} value={opt}>
                  {opt}
                </option>
              ))}
            </select>
          </label>
        </div>

        <form
          onSubmit={handleApplyFilters}
          className="flex flex-wrap items-end gap-3 border-t border-[#eef1ec] pt-4"
        >
          {preset === "CUSTOM" && (
            <>
              <label className="flex flex-col gap-1 text-xs font-medium text-[#435448]">
                From
                <input
                  type="date"
                  value={draftFrom}
                  onChange={(e) => setDraftFrom(e.target.value)}
                  className="rounded-lg border border-[#dce2d9] bg-white px-3 py-2 text-xs text-[#24382e]"
                  required
                />
              </label>
              <label className="flex flex-col gap-1 text-xs font-medium text-[#435448]">
                To
                <input
                  type="date"
                  value={draftTo}
                  onChange={(e) => setDraftTo(e.target.value)}
                  className="rounded-lg border border-[#dce2d9] bg-white px-3 py-2 text-xs text-[#24382e]"
                  required
                />
              </label>
            </>
          )}

          <label className="flex flex-col gap-1 text-xs font-medium text-[#435448]">
            Account Code (Optional)
            <input
              type="text"
              value={draftAccountCode}
              onChange={(e) => setDraftAccountCode(e.target.value)}
              placeholder="e.g. 4000, 1010, 5020"
              className="w-48 rounded-lg border border-[#dce2d9] bg-white px-3 py-2 text-xs text-[#24382e] placeholder:text-[#9aa59d]"
            />
          </label>

          <button
            type="submit"
            disabled={loading}
            className="rounded-full bg-[#294638] px-5 py-2 text-xs font-semibold text-white hover:bg-[#20382c] disabled:opacity-50"
          >
            Apply Filters
          </button>

          {(draftAccountCode.trim() !== "" ||
            appliedQuery.accountCode !== "") && (
            <button
              type="button"
              onClick={handleClearAccountFilter}
              disabled={loading}
              className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#435448] hover:bg-[#f5f6f3] disabled:opacity-50"
            >
              Clear Account Filter
            </button>
          )}
        </form>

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
          aria-label="Loading journal entries"
          className="space-y-4"
        >
          {Array.from({ length: 3 }).map((_, idx) => (
            <div
              key={idx}
              className="h-40 animate-pulse rounded-2xl border border-[#e6eae3] bg-white"
            />
          ))}
        </section>
      )}

      {/* Loaded Entries */}
      {!loading && !resolvingProperty && report && (
        <>
          {report.metadata.accountCode && (
            <div className="rounded-2xl border border-[#dce3d9] bg-white px-5 py-3 text-xs text-[#435448]">
              Showing complete double-entry journals involving account{" "}
              <strong className="font-mono text-[#294638]">
                {report.metadata.accountCode}
              </strong>
              . All offsetting debit and credit lines are preserved.
            </div>
          )}

          {report.entries.length === 0 ? (
            <section className="rounded-2xl border border-[#e4e8e0] bg-white p-8 text-center">
              {paginationDisplay?.isOutOfRange ? (
                <>
                  <h2 className="font-serif text-xl text-[#24382e]">
                    Requested page is outside the available range
                  </h2>
                  <p className="mt-2 text-xs text-[#657469]">
                    Page {report.page + 1} was requested, but there are{" "}
                    <strong>{report.totalElements}</strong> matching{" "}
                    {report.totalElements === 1 ? "entry" : "entries"} across{" "}
                    <strong>{report.totalPages}</strong>{" "}
                    {report.totalPages === 1 ? "page" : "pages"} for{" "}
                    {formatIsoDateDisplay(report.metadata.from)} –{" "}
                    {formatIsoDateDisplay(report.metadata.to)}
                    {report.metadata.accountCode
                      ? ` (account ${report.metadata.accountCode})`
                      : ""}
                    .
                  </p>
                  <div className="mt-4 flex flex-wrap justify-center gap-3">
                    <button
                      type="button"
                      onClick={() => handlePageChange(0)}
                      className="rounded-full bg-[#294638] px-4 py-2 text-xs font-semibold text-white hover:bg-[#20382c]"
                    >
                      Return to First Page
                    </button>
                    <button
                      type="button"
                      onClick={() =>
                        handlePageChange(paginationDisplay.lastPageIndex)
                      }
                      className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] hover:bg-[#f5f6f3]"
                    >
                      Go to Last Page
                    </button>
                  </div>
                </>
              ) : (
                <>
                  <h2 className="font-serif text-xl text-[#24382e]">
                    No Journal Entries Found
                  </h2>
                  <p className="mt-2 text-xs text-[#657469]">
                    No posted or reversed general ledger entries match{" "}
                    {formatIsoDateDisplay(report.metadata.from)} –{" "}
                    {formatIsoDateDisplay(report.metadata.to)}
                    {report.metadata.accountCode
                      ? ` for account ${report.metadata.accountCode}`
                      : ""}
                    .
                  </p>
                </>
              )}
            </section>
          ) : (
            <div className="space-y-4">
              {report.entries.map((entry) => (
                <JournalEntryCard
                  key={entry.id}
                  entry={entry}
                  currency={entry.currency || currency}
                  highlightAccountCode={report.metadata.accountCode}
                />
              ))}
            </div>
          )}

          {/* Pagination Bar */}
          <nav
            aria-label="Journal entries pagination"
            className="flex flex-wrap items-center justify-between gap-3 rounded-2xl border border-[#e4e8e0] bg-white px-5 py-4 text-xs text-[#59675e]"
          >
            <div>{paginationDisplay?.summaryText}</div>
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => handlePageChange(report.page - 1)}
                disabled={
                  !report.hasPrevious ||
                  Boolean(paginationDisplay?.isOutOfRange) ||
                  loading
                }
                className="rounded-full border border-[#dce2d9] bg-white px-4 py-1.5 text-xs font-medium text-[#294638] hover:bg-[#f5f6f3] disabled:cursor-not-allowed disabled:opacity-45"
              >
                Previous
              </button>
              <button
                type="button"
                onClick={() => handlePageChange(report.page + 1)}
                disabled={
                  !report.hasNext ||
                  Boolean(paginationDisplay?.isOutOfRange) ||
                  loading
                }
                className="rounded-full border border-[#dce2d9] bg-white px-4 py-1.5 text-xs font-medium text-[#294638] hover:bg-[#f5f6f3] disabled:cursor-not-allowed disabled:opacity-45"
              >
                Next
              </button>
            </div>
          </nav>
        </>
      )}
    </FinanceWorkspaceShell>
  );
}

function JournalEntryCard({
  entry,
  currency,
  highlightAccountCode,
}: {
  entry: FinanceJournalEntryItem;
  currency: string;
  highlightAccountCode: string | null;
}) {
  const isReversed = entry.status === "REVERSED";
  const isReversal = entry.entryType === "REVERSAL";

  return (
    <article className="rounded-2xl border border-[#e4e8e0] bg-white p-5">
      <div className="flex flex-wrap items-start justify-between gap-3 border-b border-[#eef1ec] pb-4">
        <div className="min-w-0 space-y-1">
          <div className="flex flex-wrap items-center gap-2">
            <span className="font-mono text-sm font-semibold text-[#294638]">
              {entry.entryNumber}
            </span>
            <span className="rounded-full bg-[#f1f4ef] px-2.5 py-0.5 text-[10px] font-medium text-[#435448]">
              {entry.entryType}
            </span>
            <span
              className={`rounded-full px-2.5 py-0.5 text-[10px] font-semibold ${
                isReversed
                  ? "bg-[#f8eae6] text-[#9c3224]"
                  : isReversal
                    ? "bg-[#f5eee6] text-[#7c5324]"
                    : "bg-[#eaf0e9] text-[#294638]"
              }`}
            >
              {entry.status}
            </span>
          </div>
          <p className="break-words text-sm font-medium text-[#24382e]">
            {entry.description}
          </p>
          <div className="flex flex-wrap items-center gap-x-4 gap-y-1 text-[11px] text-[#657469]">
            <span>
              Accounting Date:{" "}
              <strong>{formatIsoDateDisplay(entry.accountingDate)}</strong>
            </span>
            <span>
              Transaction Date:{" "}
              <strong>{formatIsoDateDisplay(entry.transactionDate)}</strong>
            </span>
            {entry.sourceType && (
              <span>
                Source: <strong>{entry.sourceType}</strong>
              </span>
            )}
            {entry.reference && (
              <span className="break-all">
                Ref: <strong>{entry.reference}</strong>
              </span>
            )}
          </div>
          {(entry.reversalOfEntryId || entry.reversedByEntryId) && (
            <div className="flex flex-wrap gap-x-4 gap-y-1 pt-1 text-[11px] text-[#7c5324]">
              {entry.reversalOfEntryId && (
                <span className="break-all">
                  Reversal of entry:{" "}
                  <code className="font-mono">{entry.reversalOfEntryId}</code>
                </span>
              )}
              {entry.reversedByEntryId && (
                <span className="break-all">
                  Reversed by entry:{" "}
                  <code className="font-mono">{entry.reversedByEntryId}</code>
                </span>
              )}
            </div>
          )}
        </div>

        <div className="text-left sm:text-right">
          <p className="text-[11px] uppercase tracking-wider text-[#6e7c72]">
            Journal Total
          </p>
          <p className="mt-0.5 font-serif text-xl tabular-nums text-[#24382e]">
            {formatInrExact(entry.totalAmount, currency)}
          </p>
        </div>
      </div>

      <div className="mt-3 overflow-x-auto">
        <table className="w-full min-w-[540px] border-collapse text-left text-xs">
          <thead>
            <tr className="border-b border-[#eef1ec] text-[11px] uppercase tracking-wider text-[#6e7c72]">
              <th className="py-2 pr-2 font-medium">#</th>
              <th className="py-2 pr-3 font-medium">Account</th>
              <th className="py-2 pr-3 font-medium">Type</th>
              <th className="py-2 pr-3 font-medium">Line Detail</th>
              <th className="py-2 pr-3 text-right font-medium">Debit</th>
              <th className="py-2 text-right font-medium">Credit</th>
            </tr>
          </thead>
          <tbody className="divide-y divide-[#f3f5f1]">
            {entry.lines.map((line) => {
              const isHighlighted =
                highlightAccountCode !== null &&
                line.accountCode === highlightAccountCode;
              return (
                <tr
                  key={line.id}
                  className={isHighlighted ? "bg-[#f3f7f2]" : undefined}
                >
                  <td className="py-2 pr-2 text-[#7a877e]">
                    {line.lineNumber}
                  </td>
                  <td className="py-2 pr-3">
                    <span className="font-mono text-[#294638]">
                      {line.accountCode}
                    </span>{" "}
                    <span className="font-medium text-[#24382e]">
                      {line.accountName}
                    </span>
                  </td>
                  <td className="py-2 pr-3 text-[11px] text-[#657469]">
                    {line.accountType}
                  </td>
                  <td className="py-2 pr-3 break-words text-[#59675e]">
                    {line.description ?? "—"}
                  </td>
                  <td className="py-2 pr-3 text-right font-medium tabular-nums text-[#24382e]">
                    {isDecimalZero(line.debitAmount)
                      ? "—"
                      : formatInrExact(line.debitAmount, currency)}
                  </td>
                  <td className="py-2 text-right font-medium tabular-nums text-[#24382e]">
                    {isDecimalZero(line.creditAmount)
                      ? "—"
                      : formatInrExact(line.creditAmount, currency)}
                  </td>
                </tr>
              );
            })}
          </tbody>
        </table>
      </div>
    </article>
  );
}

export default function FinanceJournalEntriesPage() {
  return (
    <Suspense
      fallback={
        <main className="min-h-screen bg-[#f5f6f3] p-8 text-sm text-[#59675e]">
          Loading General Ledger Journal Entries…
        </main>
      }
    >
      <JournalEntriesContent />
    </Suspense>
  );
}
