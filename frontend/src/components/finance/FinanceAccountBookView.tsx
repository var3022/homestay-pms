"use client";

import { useEffect, useMemo, useRef, useState } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { FinanceWorkspaceShell } from "@/components/finance/FinanceWorkspaceShell";
import {
  type FinanceErrorState,
  mapFinanceErrorResponse,
  resolveFinanceSessionPropertyId,
} from "@/lib/finance/client";
import {
  DEFAULT_ACCOUNT_BOOK_PAGE_SIZE,
  type DecimalAmount,
  type FinanceAccountBookResponse,
  type FinanceDashboardPreset,
  JOURNAL_PAGE_SIZE_OPTIONS,
  describeAccountBookPagination,
  formatInrExact,
  formatIsoDateDisplay,
  isDecimalNegative,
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

interface BookQueryState {
  from: string;
  to: string;
  page: number;
  size: number;
}

export function FinanceAccountBookView({
  bookKind,
}: {
  bookKind: "cashbook" | "bankbook";
}) {
  const router = useRouter();
  const searchParams = useSearchParams();
  const isCash = bookKind === "cashbook";

  const appliedQuery = useMemo<BookQueryState>(() => {
    const defaultRange = resolvePresetDateRange("THIS_MONTH");
    const qFrom = searchParams.get("from")?.trim() ?? "";
    const qTo = searchParams.get("to")?.trim() ?? "";
    const validRange =
      isValidIsoDate(qFrom) && isValidIsoDate(qTo) && qFrom <= qTo
        ? { from: qFrom, to: qTo }
        : defaultRange;
    const pag = validateJournalPagination(
      searchParams.get("page"),
      searchParams.get("size")
    );
    return {
      from: validRange.from,
      to: validRange.to,
      page: pag.page ?? 0,
      size: pag.size ?? DEFAULT_ACCOUNT_BOOK_PAGE_SIZE,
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
  const [filterValidationError, setFilterValidationError] = useState<
    string | null
  >(null);

  const [report, setReport] = useState<FinanceAccountBookResponse | null>(null);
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

    (async () => {
      try {
        const res = await fetch(
          `/api/properties/${encodeURIComponent(
            targetPropertyId
          )}/finance/${bookKind}?${params.toString()}`,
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
            `Failed to load ${isCash ? "Cashbook" : "Bankbook"} (${res.status}).`
          );
          if (seq !== requestSeqRef.current) return;
          setReport(null);
          setErrorState(mapped);
          setLoading(false);
          return;
        }

        const data = (await res.json()) as FinanceAccountBookResponse;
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
              : `Network error while loading ${isCash ? "Cashbook" : "Bankbook"}.`,
        });
        setLoading(false);
      }
    })();

    return () => controller.abort();
  }, [propertyId, appliedQuery, refreshNonce, bookKind, isCash, router]);

  const navigateWithQuery = (next: BookQueryState) => {
    const params = new URLSearchParams({
      from: next.from,
      to: next.to,
      page: String(next.page),
      size: String(next.size),
    });
    const isUnchangedUrl =
      (searchParams.get("from")?.trim() ?? "") === next.from &&
      (searchParams.get("to")?.trim() ?? "") === next.to &&
      (searchParams.get("page")?.trim() ?? "") === String(next.page) &&
      (searchParams.get("size")?.trim() ?? "") === String(next.size);
    setLoading(true);
    setErrorState(null);
    if (isUnchangedUrl) {
      setRefreshNonce((n) => n + 1);
      return;
    }
    router.push(`/dashboard/finance/${bookKind}?${params.toString()}`);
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

  const handleApplyCustomRange = (event: React.FormEvent) => {
    event.preventDefault();
    const err = validateCustomDateRange(draftFrom, draftTo);
    if (err) {
      setFilterValidationError(err);
      return;
    }
    setFilterValidationError(null);
    navigateWithQuery({
      ...appliedQuery,
      from: draftFrom.trim(),
      to: draftTo.trim(),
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
    ? describeAccountBookPagination(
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
      <span>
        GL Account:{" "}
        <strong className="font-mono text-[#294638]">
          {report.metadata.accountCode}
        </strong>{" "}
        ({report.metadata.accountName})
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
      activeTab={bookKind}
      title={isCash ? "Cashbook (GL 1010)" : "Bankbook (GL 1020)"}
      subtitle={subtitle}
      loading={loading}
      resolvingProperty={resolvingProperty}
      onRefresh={handleRefresh}
      errorState={errorState}
    >
      {/* Scope & Ledger Notice */}
      <div className="rounded-2xl border border-[#dce3d9] bg-white px-5 py-3.5 text-xs text-[#435448]">
        {isCash ? (
          <>
            <strong>General Ledger Cashbook (Account 1010):</strong> Derived
            chronologically from posted and reversed V7 journal lines. This
            reflects book cash movements, not a confirmed physical cash count.
          </>
        ) : (
          <>
            <strong>
              Ledger-Based Operating Bank Account Balance (Account 1020):
            </strong>{" "}
            Derived chronologically from posted and reversed V7 journal lines
            (clearing account 1030 excluded). This balance has not been
            reconciled against an external bank statement.
          </>
        )}
      </div>

      {/* Period & Page Size Controls */}
      <section
        aria-label={`${isCash ? "Cashbook" : "Bankbook"} reporting controls`}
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

        {preset === "CUSTOM" && (
          <form
            onSubmit={handleApplyCustomRange}
            className="flex flex-wrap items-end gap-3 border-t border-[#eef1ec] pt-4"
          >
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
          aria-label={`Loading ${isCash ? "Cashbook" : "Bankbook"}`}
          className="space-y-4"
        >
          <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-5">
            {Array.from({ length: 5 }).map((_, idx) => (
              <div
                key={idx}
                className="h-24 animate-pulse rounded-2xl border border-[#e6eae3] bg-white p-4"
              >
                <div className="h-3 w-24 rounded bg-[#e8ebe5]" />
                <div className="mt-3 h-6 w-32 rounded bg-[#edf0eb]" />
              </div>
            ))}
          </div>
          <div className="h-56 animate-pulse rounded-2xl border border-[#e6eae3] bg-white" />
        </section>
      )}

      {/* Loaded Book Content */}
      {!loading && !resolvingProperty && report && (
        <>
          {/* Full-Period Summary Cards */}
          <section
            aria-label="Full-period balance summary"
            className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-5"
          >
            <BookSummaryCard
              label={
                isCash ? "Opening Cash Balance" : "Opening Bank Book Balance"
              }
              amount={report.summary.openingBalance}
              currency={currency}
              highlightNegative
            />
            <BookSummaryCard
              label={isCash ? "Total Cash Receipts" : "Total Bank Receipts"}
              amount={report.summary.periodDebitTotal}
              currency={currency}
            />
            <BookSummaryCard
              label={isCash ? "Total Cash Payments" : "Total Bank Payments"}
              amount={report.summary.periodCreditTotal}
              currency={currency}
            />
            <BookSummaryCard
              label={isCash ? "Net Cash Movement" : "Net Bank Movement"}
              amount={report.summary.periodNetMovement}
              currency={currency}
              highlightNegative
            />
            <BookSummaryCard
              label={
                isCash ? "Closing Cash Balance" : "Closing Bank Book Balance"
              }
              amount={report.summary.closingBalance}
              currency={currency}
              highlightNegative
              emphasized
            />
          </section>

          {/* Chronological Movement Table or Empty / Out-of-Range State */}
          {report.movements.length === 0 ? (
            <section className="rounded-2xl border border-[#e4e8e0] bg-white p-8 text-center">
              {paginationDisplay?.isOutOfRange ? (
                <>
                  <h2 className="font-serif text-xl text-[#24382e]">
                    Requested page is outside the available range
                  </h2>
                  <p className="mt-2 text-xs text-[#657469]">
                    Page {report.page + 1} was requested, but there are{" "}
                    <strong>{report.totalElements}</strong> matching{" "}
                    {report.totalElements === 1 ? "movement" : "movements"}{" "}
                    across <strong>{report.totalPages}</strong>{" "}
                    {report.totalPages === 1 ? "page" : "pages"} for{" "}
                    {formatIsoDateDisplay(report.metadata.from)} –{" "}
                    {formatIsoDateDisplay(report.metadata.to)}.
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
                    No Account Movements Found
                  </h2>
                  <p className="mt-2 text-xs text-[#657469]">
                    No posted or reversed movements recorded on account{" "}
                    {report.metadata.accountCode} between{" "}
                    {formatIsoDateDisplay(report.metadata.from)} and{" "}
                    {formatIsoDateDisplay(report.metadata.to)}.
                  </p>
                </>
              )}
            </section>
          ) : (
            <section className="rounded-2xl border border-[#e4e8e0] bg-white p-5">
              <div className="flex flex-wrap items-baseline justify-between gap-2 pb-3">
                <h2 className="font-serif text-xl text-[#24382e]">
                  Chronological Movements
                </h2>
                <p className="text-xs text-[#657469]">
                  Each row represents one journal line affecting account{" "}
                  <strong className="font-mono">
                    {report.metadata.accountCode}
                  </strong>
                </p>
              </div>

              <div className="overflow-x-auto">
                <table className="w-full min-w-[920px] border-collapse text-left text-xs">
                  <thead>
                    <tr className="border-b border-[#e5e9e2] text-[11px] uppercase tracking-wider text-[#6e7c72]">
                      <th className="py-2.5 pr-3 font-medium">Date</th>
                      <th className="py-2.5 pr-3 font-medium">Entry / Line</th>
                      <th className="py-2.5 pr-3 font-medium">Type / Status</th>
                      <th className="py-2.5 pr-3 font-medium">Description</th>
                      <th className="py-2.5 pr-3 font-medium">
                        Source / Reference
                      </th>
                      <th className="py-2.5 pr-3 text-right font-medium">
                        Receipt (Debit)
                      </th>
                      <th className="py-2.5 pr-3 text-right font-medium">
                        Payment (Credit)
                      </th>
                      <th className="py-2.5 pr-3 text-right font-medium">
                        Running Balance
                      </th>
                      <th className="py-2.5 text-right font-medium">Journal</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-[#eef1ec]">
                    {report.movements.map((mov) => {
                      const negRunning = isDecimalNegative(mov.runningBalance);
                      const isReversed = mov.entryStatus === "REVERSED";
                      const isReversal = mov.entryType === "REVERSAL";
                      const journalHref = `/dashboard/finance/journal-entries?from=${encodeURIComponent(
                        report.metadata.from
                      )}&to=${encodeURIComponent(
                        report.metadata.to
                      )}&accountCode=${encodeURIComponent(
                        report.metadata.accountCode
                      )}`;

                      return (
                        <tr key={mov.journalLineId} className="hover:bg-[#f9faf7]">
                          <td className="whitespace-nowrap py-3 pr-3 text-[#435448]">
                            {formatIsoDateDisplay(mov.accountingDate)}
                          </td>
                          <td className="whitespace-nowrap py-3 pr-3">
                            <span className="font-mono font-semibold text-[#294638]">
                              {mov.entryNumber}
                            </span>
                            <span className="ml-1.5 text-[11px] text-[#7a877e]">
                              L{mov.lineNumber}
                            </span>
                          </td>
                          <td className="py-3 pr-3">
                            <div className="flex flex-wrap gap-1">
                              <span className="rounded-full bg-[#f1f4ef] px-2 py-0.5 text-[10px] font-medium text-[#435448]">
                                {mov.entryType}
                              </span>
                              <span
                                className={`rounded-full px-2 py-0.5 text-[10px] font-semibold ${
                                  isReversed
                                    ? "bg-[#f8eae6] text-[#9c3224]"
                                    : isReversal
                                      ? "bg-[#f5eee6] text-[#7c5324]"
                                      : "bg-[#eaf0e9] text-[#294638]"
                                }`}
                              >
                                {mov.entryStatus}
                              </span>
                            </div>
                          </td>
                          <td className="max-w-xs py-3 pr-3 break-words text-[#24382e]">
                            <p className="font-medium">
                              {mov.journalDescription}
                            </p>
                            {mov.lineDescription &&
                              mov.lineDescription !== mov.journalDescription && (
                                <p className="mt-0.5 text-[11px] text-[#657469]">
                                  {mov.lineDescription}
                                </p>
                              )}
                            {(mov.reversalOfEntryId || mov.reversedByEntryId) && (
                              <p className="mt-0.5 text-[11px] text-[#7c5324]">
                                {mov.reversalOfEntryId
                                  ? `Reversal of ${mov.reversalOfEntryId}`
                                  : `Reversed by ${mov.reversedByEntryId}`}
                              </p>
                            )}
                          </td>
                          <td className="max-w-[180px] py-3 pr-3 break-all text-[11px] text-[#59675e]">
                            {mov.sourceType && (
                              <span className="block font-medium text-[#435448]">
                                {mov.sourceType}
                              </span>
                            )}
                            {mov.reference ?? "—"}
                          </td>
                          <td className="whitespace-nowrap py-3 pr-3 text-right font-medium tabular-nums text-[#24382e]">
                            {isDecimalZero(mov.debitAmount)
                              ? "—"
                              : formatInrExact(mov.debitAmount, currency)}
                          </td>
                          <td className="whitespace-nowrap py-3 pr-3 text-right font-medium tabular-nums text-[#24382e]">
                            {isDecimalZero(mov.creditAmount)
                              ? "—"
                              : formatInrExact(mov.creditAmount, currency)}
                          </td>
                          <td
                            className={`whitespace-nowrap py-3 pr-3 text-right font-semibold tabular-nums ${
                              negRunning ? "text-[#9c3224]" : "text-[#24382e]"
                            }`}
                          >
                            {formatInrExact(mov.runningBalance, currency)}
                          </td>
                          <td className="whitespace-nowrap py-3 text-right">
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
                </table>
              </div>
            </section>
          )}

          {/* Pagination Bar */}
          <nav
            aria-label={`${isCash ? "Cashbook" : "Bankbook"} pagination`}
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

function BookSummaryCard({
  label,
  amount,
  currency,
  highlightNegative = false,
  emphasized = false,
}: {
  label: string;
  amount: DecimalAmount;
  currency: string;
  highlightNegative?: boolean;
  emphasized?: boolean;
}) {
  const negative = isDecimalNegative(amount);
  return (
    <article
      className={`rounded-2xl border bg-white p-4 ${
        emphasized ? "border-[#b9c8bc] ring-1 ring-[#dfe6df]" : "border-[#e4e8e0]"
      }`}
    >
      <p className="text-xs font-medium text-[#5e6d63]">{label}</p>
      <p
        className={`mt-2 font-serif text-xl tabular-nums ${
          highlightNegative && negative ? "text-[#9c3224]" : "text-[#24382e]"
        }`}
      >
        {formatInrExact(amount, currency)}
      </p>
    </article>
  );
}
