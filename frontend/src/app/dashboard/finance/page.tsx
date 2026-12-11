"use client";

import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import Link from "next/link";
import { useRouter } from "next/navigation";
import { StaffHeader } from "../StaffHeader";
import {
  type FinanceDashboardPreset,
  type FinanceDashboardResponse,
  formatInrExact,
  formatIsoDateDisplay,
  getReconciliationChecks,
  hasZeroPeriodActivity,
  isDecimalNegative,
  isZeroActivityDashboard,
  validateCustomDateRange,
} from "@/lib/finance/reporting";

const PRESET_OPTIONS: { value: FinanceDashboardPreset; label: string }[] = [
  { value: "TODAY", label: "Today" },
  { value: "THIS_MONTH", label: "This Month" },
  { value: "LAST_MONTH", label: "Last Month" },
  { value: "CUSTOM", label: "Custom Range" },
];

type ErrorKind = "forbidden" | "not_found" | "config_or_validation" | "network";

interface DashboardErrorState {
  kind: ErrorKind;
  message: string;
}

async function extractErrorMessage(
  response: Response,
  fallback: string
): Promise<string> {
  try {
    const ct = response.headers.get("content-type") ?? "";
    const body = ct.includes("application/json")
      ? await response.json()
      : await response.text();
    if (typeof body === "string" && body.trim()) return body.trim();
    if (body && typeof body === "object") {
      const obj = body as Record<string, unknown>;
      const candidate = obj.message ?? obj.detail ?? obj.error;
      if (typeof candidate === "string" && candidate.trim()) {
        return candidate.trim();
      }
    }
  } catch {
    // ignore parse error
  }
  return fallback;
}

export default function FinanceDashboardPage() {
  const router = useRouter();

  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [resolvingProperty, setResolvingProperty] = useState(true);

  const [preset, setPreset] = useState<FinanceDashboardPreset>("THIS_MONTH");
  const [customFrom, setCustomFrom] = useState("");
  const [customTo, setCustomTo] = useState("");
  const [appliedCustomRange, setAppliedCustomRange] = useState<{
    from: string;
    to: string;
  } | null>(null);
  const [filterValidationError, setFilterValidationError] = useState<
    string | null
  >(null);

  const [dashboard, setDashboard] = useState<FinanceDashboardResponse | null>(
    null
  );
  const [loading, setLoading] = useState(true);
  const [errorState, setErrorState] = useState<DashboardErrorState | null>(null);

  const requestSeqRef = useRef(0);
  const abortControllerRef = useRef<AbortController | null>(null);

  useEffect(() => {
    let active = true;
    async function resolveServerProperty() {
      setResolvingProperty(true);
      try {
        const sessionRes = await fetch("/api/auth/session", {
          cache: "no-store",
        });
        if (sessionRes.status === 401) {
          router.replace("/login");
          return;
        }
        if (sessionRes.ok) {
          const sessionJson = (await sessionRes.json()) as {
            authenticated?: boolean;
            propertyId?: string | null;
          };
          if (sessionJson.authenticated === false) {
            router.replace("/login");
            return;
          }
          if (sessionJson.propertyId) {
            if (active) {
              setPropertyId(sessionJson.propertyId);
              setResolvingProperty(false);
            }
            return;
          }
        }

        // Fallback to server-scoped rooms only when PMS_PROPERTY_ID is not exposed in session
        const roomsRes = await fetch("/api/rooms", { cache: "no-store" });
        if (roomsRes.status === 401) {
          router.replace("/login");
          return;
        }
        if (roomsRes.ok) {
          const rooms = (await roomsRes.json()) as Array<{
            propertyId?: string;
          }>;
          const distinctProps = new Set(
            Array.isArray(rooms)
              ? rooms
                  .map((r) => r?.propertyId)
                  .filter((id): id is string => Boolean(id))
              : []
          );
          if (distinctProps.size === 1 && active) {
            setPropertyId([...distinctProps][0]);
            setResolvingProperty(false);
            return;
          }
        }

        if (active) {
          setErrorState({
            kind: "not_found",
            message:
              "Active property could not be resolved for this staff session.",
          });
          setLoading(false);
          setResolvingProperty(false);
        }
      } catch {
        if (active) {
          setErrorState({
            kind: "network",
            message: "Network error while resolving active property.",
          });
          setLoading(false);
          setResolvingProperty(false);
        }
      }
    }

    void resolveServerProperty();
    return () => {
      active = false;
    };
  }, [router]);

  const fetchDashboard = useCallback(
    async (
      targetPropertyId: string,
      targetPreset: FinanceDashboardPreset,
      customRange: { from: string; to: string } | null
    ) => {
      if (targetPreset === "CUSTOM" && !customRange) {
        return;
      }

      abortControllerRef.current?.abort();
      const controller = new AbortController();
      abortControllerRef.current = controller;
      const seq = ++requestSeqRef.current;

      setLoading(true);
      setErrorState(null);

      const params = new URLSearchParams({ preset: targetPreset });
      if (targetPreset === "CUSTOM" && customRange) {
        params.set("from", customRange.from);
        params.set("to", customRange.to);
      }

      try {
        const res = await fetch(
          `/api/properties/${encodeURIComponent(
            targetPropertyId
          )}/finance/dashboard?${params.toString()}`,
          { cache: "no-store", signal: controller.signal }
        );

        if (seq !== requestSeqRef.current) return;

        if (res.status === 401) {
          setDashboard(null);
          router.replace("/login");
          return;
        }
        if (res.status === 403) {
          setDashboard(null);
          setErrorState({
            kind: "forbidden",
            message:
              "Restricted access: Your staff role does not have permission to view property finance reports (ACCOUNTANT, PROPERTY_ADMIN, or SUPER_ADMIN required).",
          });
          setLoading(false);
          return;
        }
        if (res.status === 404) {
          setDashboard(null);
          setErrorState({
            kind: "not_found",
            message: "Property finance report was not found or is outside your assigned scope.",
          });
          setLoading(false);
          return;
        }
        if (!res.ok) {
          const msg = await extractErrorMessage(
            res,
            `Failed to load finance report (${res.status}).`
          );
          setDashboard(null);
          setErrorState({
            kind: res.status === 400 ? "config_or_validation" : "network",
            message: msg,
          });
          setLoading(false);
          return;
        }

        const data = (await res.json()) as FinanceDashboardResponse;
        if (seq !== requestSeqRef.current) return;

        setDashboard(data);
        setErrorState(null);
        setLoading(false);
      } catch (err) {
        if (controller.signal.aborted || seq !== requestSeqRef.current) {
          return;
        }
        setDashboard(null);
        setErrorState({
          kind: "network",
          message:
            err instanceof Error
              ? err.message
              : "Network error while loading property finance report.",
        });
        setLoading(false);
      }
    },
    [router]
  );

  useEffect(() => {
    if (!propertyId) return;
    if (preset === "CUSTOM" && !appliedCustomRange) return;
    const timer = setTimeout(() => {
      void fetchDashboard(propertyId, preset, appliedCustomRange);
    }, 0);
    return () => clearTimeout(timer);
  }, [propertyId, preset, appliedCustomRange, fetchDashboard]);

  useEffect(() => {
    return () => {
      abortControllerRef.current?.abort();
    };
  }, []);

  function handlePresetSelect(nextPreset: FinanceDashboardPreset) {
    setFilterValidationError(null);
    setPreset(nextPreset);
    if (nextPreset !== "CUSTOM") {
      setAppliedCustomRange(null);
    } else if (customFrom && customTo) {
      const err = validateCustomDateRange(customFrom, customTo);
      if (!err) {
        setAppliedCustomRange({ from: customFrom.trim(), to: customTo.trim() });
      }
    }
  }

  function handleApplyCustomRange(event: React.FormEvent) {
    event.preventDefault();
    const validationErr = validateCustomDateRange(customFrom, customTo);
    if (validationErr) {
      setFilterValidationError(validationErr);
      return;
    }
    setFilterValidationError(null);
    setAppliedCustomRange({ from: customFrom.trim(), to: customTo.trim() });
  }

  function handleRefresh() {
    if (!propertyId) return;
    if (preset === "CUSTOM") {
      const validationErr = validateCustomDateRange(customFrom, customTo);
      if (validationErr) {
        setFilterValidationError(validationErr);
        return;
      }
      setFilterValidationError(null);
      const nextRange = { from: customFrom.trim(), to: customTo.trim() };
      setAppliedCustomRange(nextRange);
      void fetchDashboard(propertyId, "CUSTOM", nextRange);
      return;
    }
    void fetchDashboard(propertyId, preset, null);
  }

  const reconciliationChecks = useMemo(
    () =>
      dashboard ? getReconciliationChecks(dashboard.reconciliation) : [],
    [dashboard]
  );
  const failedCheckCount = useMemo(
    () => reconciliationChecks.filter((c) => !c.passed).length,
    [reconciliationChecks]
  );
  const isZeroActivity = useMemo(
    () => (dashboard ? isZeroActivityDashboard(dashboard) : false),
    [dashboard]
  );
  const isZeroPeriodOnly = useMemo(
    () =>
      dashboard
        ? !isZeroActivityDashboard(dashboard) && hasZeroPeriodActivity(dashboard)
        : false,
    [dashboard]
  );

  const currency = dashboard?.metadata.currency || "INR";

  return (
    <main className="min-h-screen overflow-x-hidden bg-[#f5f6f3] text-[#24382e]">
      <div className="flex min-h-screen flex-col md:flex-row">
        {/* Navigation Sidebar */}
        <aside className="flex w-full shrink-0 flex-col border-b border-[#e1e6df] bg-white md:min-h-screen md:w-64 md:border-b-0 md:border-r">
          <Link
            href="/dashboard"
            className="flex items-center gap-3 px-5 py-5 sm:px-7 md:px-6"
          >
            <span className="flex h-10 w-10 items-center justify-center rounded-xl bg-[#294638] font-serif text-xl text-white">
              H.
            </span>
            <span>
              <span className="block font-serif text-lg">Homestay PMS</span>
              <span className="block text-xs text-[#7a877e]">
                PROPERTY MANAGEMENT
              </span>
            </span>
          </Link>

          <nav className="flex gap-2 overflow-x-auto px-4 pb-4 md:flex-1 md:flex-col md:px-3 md:pt-7">
            <Link
              href="/dashboard"
              className="shrink-0 rounded-lg px-4 py-3 text-sm text-[#59675e] hover:bg-[#f3f5f1] md:w-full"
            >
              ▦ &nbsp; Overview
            </Link>
            <Link
              href="/dashboard/reservations"
              className="shrink-0 rounded-lg px-4 py-3 text-sm text-[#59675e] hover:bg-[#f3f5f1] md:w-full"
            >
              ▤ &nbsp; Reservations
            </Link>
            <Link
              href="/dashboard/calendar"
              className="shrink-0 rounded-lg px-4 py-3 text-sm text-[#59675e] hover:bg-[#f3f5f1] md:w-full"
            >
              ◫ &nbsp; Calendar
            </Link>
            <Link
              href="/dashboard/rooms"
              className="shrink-0 rounded-lg px-4 py-3 text-sm text-[#59675e] hover:bg-[#f3f5f1] md:w-full"
            >
              ⌂ &nbsp; Rooms &amp; Housekeeping
            </Link>
            <Link
              href="/dashboard/finance"
              className="shrink-0 rounded-lg bg-[#eaf0e9] px-4 py-3 text-sm font-semibold text-[#294638] md:w-full"
            >
              ₹ &nbsp; Finance
            </Link>
            <div className="hidden flex-col gap-1 pl-5 md:flex">
              <Link
                href="/dashboard/finance"
                className="rounded-lg bg-[#294638] px-3 py-2 text-xs font-semibold text-white"
              >
                Finance Overview
              </Link>
              <Link
                href="/dashboard/finance/manual-entry"
                className="rounded-lg px-3 py-2 text-xs text-[#59675e] hover:bg-[#f3f5f1]"
              >
                Record Transactions
              </Link>
              <Link
                href="/dashboard/finance/fixed-assets"
                className="rounded-lg px-3 py-2 text-xs text-[#59675e] hover:bg-[#f3f5f1]"
              >
                Fixed Assets
              </Link>
              <Link
                href="/dashboard/finance/profit-loss"
                className="rounded-lg px-3 py-2 text-xs text-[#59675e] hover:bg-[#f3f5f1]"
              >
                Detailed Profit &amp; Loss
              </Link>
              <Link
                href="/dashboard/finance/journal-entries"
                className="rounded-lg px-3 py-2 text-xs text-[#59675e] hover:bg-[#f3f5f1]"
              >
                Journal Entries
              </Link>
              <Link
                href="/dashboard/finance/cashbook"
                className="rounded-lg px-3 py-2 text-xs text-[#59675e] hover:bg-[#f3f5f1]"
              >
                Cashbook
              </Link>
              <Link
                href="/dashboard/finance/refund-requests"
                className="rounded-lg px-3 py-2 text-xs text-[#59675e] hover:bg-[#f3f5f1]"
              >
                Refund Evidence (Read-only)
              </Link>
              <Link
                href="/dashboard/finance/bankbook"
                className="rounded-lg px-3 py-2 text-xs text-[#59675e] hover:bg-[#f3f5f1]"
              >
                Bankbook
              </Link>
            </div>
            <span
              aria-disabled="true"
              className="shrink-0 flex items-center justify-between rounded-lg px-4 py-3 text-sm text-[#9aa59d] cursor-not-allowed md:w-full"
            >
              <span>◎ &nbsp; Guests</span>
              <span className="rounded-full bg-[#f0f2ee] px-2 py-0.5 text-[10px] font-medium text-[#7a877e]">
                Coming soon
              </span>
            </span>
            <span
              aria-disabled="true"
              className="shrink-0 flex items-center justify-between rounded-lg px-4 py-3 text-sm text-[#9aa59d] cursor-not-allowed md:mt-auto md:w-full"
            >
              <span>⚙ &nbsp; Settings</span>
              <span className="rounded-full bg-[#f0f2ee] px-2 py-0.5 text-[10px] font-medium text-[#7a877e]">
                Coming soon
              </span>
            </span>
          </nav>

          <div className="hidden border-t border-[#e8ebe5] p-5 md:block">
            <p className="text-xs text-[#7a877e]">STAFF WORKSPACE</p>
            <p className="mt-1 text-sm font-medium">Property Finance</p>
          </div>
        </aside>

        {/* Main Content */}
        <div className="flex min-w-0 flex-1 flex-col">
          <header className="flex flex-wrap items-center justify-between gap-4 border-b border-[#e5e9e2] bg-white px-5 py-5 sm:px-7">
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2 text-xs text-[#7a877e]">
                <Link href="/dashboard" className="hover:underline">
                  ← Back to overview
                </Link>
                <span>•</span>
                <span>GENERAL LEDGER REPORTING</span>
              </div>
              <h1 className="mt-1 font-serif text-2xl text-[#24382e] sm:text-3xl">
                Finance Overview
              </h1>
              {dashboard && (
                <p className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-[#59675e]">
                  <span className="font-semibold text-[#294638]">
                    {dashboard.metadata.propertyName}
                  </span>
                  <span>Currency: {dashboard.metadata.currency}</span>
                  <span>Timezone: {dashboard.metadata.propertyTimezone}</span>
                  <span>
                    Period:{" "}
                    <strong>
                      {formatIsoDateDisplay(dashboard.metadata.from)} –{" "}
                      {formatIsoDateDisplay(dashboard.metadata.to)}
                    </strong>
                  </span>
                  <span>
                    Balances as of:{" "}
                    <strong>
                      {formatIsoDateDisplay(dashboard.metadata.asOf)}
                    </strong>
                  </span>
                </p>
              )}
            </div>

            <div className="flex flex-wrap items-center gap-2 sm:gap-3">
              {(!errorState || errorState.kind !== "forbidden") && (
                <>
                  <Link
                    href="/dashboard/finance/manual-entry"
                    className="rounded-full bg-[#294638] px-4 py-2 text-xs font-semibold text-white transition hover:bg-[#355746]"
                  >
                    Record a Transaction
                  </Link>
                  <Link
                    href="/dashboard/finance/fixed-assets"
                    className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] transition hover:bg-[#f5f6f3]"
                  >
                    Fixed Assets
                  </Link>
                  <Link
                    href="/dashboard/finance/profit-loss"
                    className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] transition hover:bg-[#f5f6f3]"
                  >
                    Detailed Profit &amp; Loss
                  </Link>
                  <Link
                    href="/dashboard/finance/journal-entries"
                    className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] transition hover:bg-[#f5f6f3]"
                  >
                    Journal Entries
                  </Link>
                  <Link
                    href="/dashboard/finance/cashbook"
                    className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] transition hover:bg-[#f5f6f3]"
                  >
                    Cashbook
                  </Link>
                  <Link
                    href="/dashboard/finance/refund-requests"
                    className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] transition hover:bg-[#f5f6f3]"
                  >
                    Refund Evidence
                  </Link>
                  <Link
                    href="/dashboard/finance/bankbook"
                    className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] transition hover:bg-[#f5f6f3]"
                  >
                    Bankbook
                  </Link>
                </>
              )}
              <button
                type="button"
                onClick={handleRefresh}
                disabled={loading || resolvingProperty}
                className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] transition hover:bg-[#f5f6f3] disabled:opacity-50"
              >
                {loading ? "Refreshing…" : "Refresh"}
              </button>
              <StaffHeader />
            </div>
          </header>

          <div className="mx-auto w-full max-w-7xl space-y-6 px-4 py-6 sm:px-7">
            {/* Period Controls */}
            <section
              aria-label="Reporting period controls"
              className="rounded-2xl border border-[#e4e8e0] bg-white p-4 sm:p-5 space-y-4"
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

                {dashboard && (
                  <p className="text-xs text-[#657469]">
                    Accrual ledger figures ({dashboard.metadata.currency}) •
                    Point-in-time balances through{" "}
                    {formatIsoDateDisplay(dashboard.metadata.asOf)}
                  </p>
                )}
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
                <div
                  role="alert"
                  className="rounded-xl border border-[#e6c6c6] bg-[#fdf4f4] px-4 py-3 text-xs text-[#8a2626]"
                >
                  {filterValidationError}
                </div>
              )}
            </section>

            {/* Error States (Never substitute invented ₹0 figures) */}
            {errorState && (
              <section
                role="alert"
                className={`rounded-2xl border p-6 space-y-3 ${
                  errorState.kind === "forbidden"
                    ? "border-[#e7d6c3] bg-[#fdf8f1] text-[#7c5319]"
                    : "border-[#e6c6c6] bg-[#fdf4f4] text-[#8a2626]"
                }`}
              >
                <h2 className="font-serif text-lg">
                  {errorState.kind === "forbidden"
                    ? "Restricted Finance Access"
                    : errorState.kind === "not_found"
                    ? "Property Report Unavailable"
                    : errorState.kind === "config_or_validation"
                    ? "Accounting Configuration or Filter Issue"
                    : "Unable to Load Finance Data"}
                </h2>
                <p className="text-sm">{errorState.message}</p>
                {errorState.kind === "network" && (
                  <button
                    type="button"
                    onClick={handleRefresh}
                    className="rounded-full border border-[#d9a8a8] bg-white px-4 py-1.5 text-xs font-semibold text-[#8a2626] hover:bg-[#faf0f0]"
                  >
                    Retry
                  </button>
                )}
              </section>
            )}

            {/* Loading Skeleton */}
            {(loading || resolvingProperty) && !errorState && (
              <section
                aria-label="Loading finance report"
                className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-3"
              >
                {Array.from({ length: 6 }).map((_, idx) => (
                  <div
                    key={idx}
                    className="h-28 animate-pulse rounded-2xl border border-[#e4e8e0] bg-white p-5"
                  >
                    <div className="h-3 w-28 rounded bg-[#e8ebe5]" />
                    <div className="mt-4 h-7 w-36 rounded bg-[#edf0eb]" />
                  </div>
                ))}
              </section>
            )}

            {/* Loaded Dashboard Content */}
            {!loading && !resolvingProperty && !errorState && dashboard && (
              <>
                {isZeroActivity && (
                  <div className="rounded-2xl border border-[#dce3d9] bg-white px-5 py-4 text-xs text-[#546259]">
                    <strong>No recorded financial balances:</strong>{" "}
                    {dashboard.metadata.propertyName} has valid accounting
                    configuration and balanced ledger status, with no posted
                    journal entries recorded for this period or as-of date.
                  </div>
                )}
                {isZeroPeriodOnly && (
                  <div className="rounded-2xl border border-[#dce3d9] bg-white px-5 py-4 text-xs text-[#546259]">
                    <strong>No posted activity in the selected period:</strong>{" "}
                    Revenue and expenses for{" "}
                    {formatIsoDateDisplay(dashboard.metadata.from)} –{" "}
                    {formatIsoDateDisplay(dashboard.metadata.to)} are ₹0.00,
                    while existing as-of balances through{" "}
                    {formatIsoDateDisplay(dashboard.metadata.asOf)} remain shown
                    below.
                  </div>
                )}

                {/* Period Metrics (Accrual P&L Activity) */}
                <section className="space-y-3">
                  <div>
                    <h2 className="font-serif text-xl text-[#24382e]">
                      Period Performance (Accrual Activity)
                    </h2>
                    <p className="text-xs text-[#657469]">
                      Activity from{" "}
                      {formatIsoDateDisplay(dashboard.metadata.from)} to{" "}
                      {formatIsoDateDisplay(dashboard.metadata.to)}. Revenue
                      reflects posted earned charges, not bookings or advance
                      receipts.
                    </p>
                  </div>

                  <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-3">
                    <MetricCard
                      label="Room Revenue (Posted Earned)"
                      amount={dashboard.periodMetrics.roomRevenue}
                      currency={currency}
                      note="Earned room accommodation revenue (Account 4000), not reservation estimates."
                    />
                    <MetricCard
                      label="Total Operating Revenue"
                      amount={dashboard.periodMetrics.totalOperatingRevenue}
                      currency={currency}
                      note="All posted revenue accounts net of contra-revenue discounts."
                    />
                    <MetricCard
                      label="Operating Expenses (Excl. Depreciation)"
                      amount={
                        dashboard.periodMetrics
                          .operatingExpensesExcludingDepreciation
                      }
                      currency={currency}
                      note="Posted operating expenses; excludes asset acquisitions and bill settlements."
                    />
                    <MetricCard
                      label="Depreciation Expense"
                      amount={dashboard.periodMetrics.depreciationExpense}
                      currency={currency}
                      note="Non-cash fixed asset depreciation expense (Account 5400)."
                    />
                    <MetricCard
                      label="Operating Result Before Depreciation"
                      amount={
                        dashboard.periodMetrics
                          .operatingResultBeforeDepreciation
                      }
                      currency={currency}
                      note="Total operating revenue minus operating expenses before depreciation."
                    />
                    <MetricCard
                      label="Net Accounting Profit / (Loss)"
                      amount={dashboard.periodMetrics.netAccountingProfit}
                      currency={currency}
                      highlight
                      note="Accrual accounting profit after depreciation, not cash flow."
                    />
                  </div>
                </section>

                {/* As-Of Balances (Point-in-Time) */}
                <section className="space-y-3">
                  <div>
                    <h2 className="font-serif text-xl text-[#24382e]">
                      Financial Position (As of{" "}
                      {formatIsoDateDisplay(dashboard.metadata.asOf)})
                    </h2>
                    <p className="text-xs text-[#657469]">
                      Opening-to-date balances through{" "}
                      {formatIsoDateDisplay(dashboard.metadata.asOf)}. Cash and
                      bank are point-in-time asset balances, not period revenue.
                    </p>
                  </div>

                  <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-3">
                    <MetricCard
                      label="Cash Balance (As-of)"
                      amount={dashboard.asOfBalances.cash}
                      currency={currency}
                      note="Physical cash on hand (Account 1010), not revenue."
                    />
                    <MetricCard
                      label="Bank Balance (As-of)"
                      amount={dashboard.asOfBalances.bank}
                      currency={currency}
                      note="Operating bank account balance (Account 1020), not revenue."
                    />
                    <MetricCard
                      label="Payment Gateway Clearing"
                      amount={dashboard.asOfBalances.paymentGatewayClearing}
                      currency={currency}
                      note="Pending gateway clearing funds (Account 1030)."
                    />
                    <MetricCard
                      label="Outstanding Guest AR"
                      amount={dashboard.asOfBalances.guestAr}
                      currency={currency}
                      note="Money owed by guests on posted charges (Account 1100). Zero AR does not prove all booked nights were earned."
                    />
                    <MetricCard
                      label="Unapplied Guest Advances (Liability)"
                      amount={dashboard.asOfBalances.unappliedGuestAdvances}
                      currency={currency}
                      note="Advance deposits held as unearned liability (Account 2100), not revenue."
                    />
                    <MetricCard
                      label="Accounts Payable"
                      amount={dashboard.asOfBalances.accountsPayable}
                      currency={currency}
                      note="Unpaid supplier bills owed by the property (Account 2010)."
                    />
                    <MetricCard
                      label="Owner Capital Contributions (Equity)"
                      amount={dashboard.asOfBalances.ownerCapitalContributions}
                      currency={currency}
                      note="Contributed owner equity (Account 3010), excluded from profit."
                    />
                    <MetricCard
                      label="Fixed Asset Gross Cost"
                      amount={dashboard.asOfBalances.fixedAssetGrossCost}
                      currency={currency}
                      note="Capitalized fixed-asset investments, not immediate expenses."
                    />
                    <MetricCard
                      label="Accumulated Depreciation"
                      amount={dashboard.asOfBalances.accumulatedDepreciation}
                      currency={currency}
                      note="Cumulative contra-asset depreciation (Account 1590)."
                    />
                    <MetricCard
                      label="Fixed Asset Net Book Value"
                      amount={dashboard.asOfBalances.fixedAssetNetBookValue}
                      currency={currency}
                      note="Fixed asset gross cost minus accumulated depreciation."
                    />
                  </div>
                </section>

                {/* Ledger & Subledger Reconciliation */}
                <section className="rounded-2xl border border-[#e4e8e0] bg-white p-5 space-y-4">
                  <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[#eef1ec] pb-3">
                    <div>
                      <h2 className="font-serif text-xl text-[#24382e]">
                        Ledger &amp; Subledger Reconciliation
                      </h2>
                      <p className="text-xs text-[#657469]">
                        Independent verification checks across posted general
                        ledger totals, balance-sheet equation, and guest
                        subledgers.
                      </p>
                    </div>
                    <span
                      className={`rounded-full px-3 py-1 text-xs font-semibold ${
                        failedCheckCount === 0
                          ? "bg-[#eaf3ec] text-[#1f5137]"
                          : "bg-[#fdf4f4] text-[#8a2626]"
                      }`}
                    >
                      {failedCheckCount === 0
                        ? "4 of 4 Checks Passed"
                        : `${failedCheckCount} Reconciliation Mismatch${
                            failedCheckCount > 1 ? "es" : ""
                          } Detected`}
                    </span>
                  </div>

                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2 lg:grid-cols-4">
                    <div className="rounded-xl bg-[#f8f9f6] p-3">
                      <p className="text-[11px] text-[#657469]">
                        Period Debits
                      </p>
                      <p className="mt-1 text-sm font-semibold text-[#24382e]">
                        {formatInrExact(
                          dashboard.reconciliation.periodDebitTotal,
                          currency
                        )}
                      </p>
                    </div>
                    <div className="rounded-xl bg-[#f8f9f6] p-3">
                      <p className="text-[11px] text-[#657469]">
                        Period Credits
                      </p>
                      <p className="mt-1 text-sm font-semibold text-[#24382e]">
                        {formatInrExact(
                          dashboard.reconciliation.periodCreditTotal,
                          currency
                        )}
                      </p>
                    </div>
                    <div className="rounded-xl bg-[#f8f9f6] p-3">
                      <p className="text-[11px] text-[#657469]">
                        As-of Debits
                      </p>
                      <p className="mt-1 text-sm font-semibold text-[#24382e]">
                        {formatInrExact(
                          dashboard.reconciliation.asOfDebitTotal,
                          currency
                        )}
                      </p>
                    </div>
                    <div className="rounded-xl bg-[#f8f9f6] p-3">
                      <p className="text-[11px] text-[#657469]">
                        As-of Credits
                      </p>
                      <p className="mt-1 text-sm font-semibold text-[#24382e]">
                        {formatInrExact(
                          dashboard.reconciliation.asOfCreditTotal,
                          currency
                        )}
                      </p>
                    </div>
                  </div>

                  <div className="divide-y divide-[#eef1ec] rounded-xl border border-[#e8ebe5]">
                    {reconciliationChecks.map((check) => (
                      <div
                        key={check.key}
                        className="flex flex-wrap items-center justify-between gap-3 px-4 py-3"
                      >
                        <div className="min-w-0 flex-1">
                          <p className="text-sm font-medium text-[#24382e]">
                            {check.label}
                          </p>
                          <p className="text-xs text-[#657469] break-words">
                            {check.detail}
                          </p>
                        </div>
                        <div className="flex flex-wrap items-center gap-2">
                          {!check.passed && (
                            <span className="text-xs font-semibold text-[#8a2626]">
                              Diff: {formatInrExact(check.difference, currency)}
                            </span>
                          )}
                          <span
                            className={`rounded-full px-2.5 py-0.5 text-xs font-semibold ${
                              check.passed
                                ? "bg-[#eaf3ec] text-[#1f5137]"
                                : "bg-[#fdf4f4] text-[#8a2626]"
                            }`}
                          >
                            {check.status}
                          </span>
                        </div>
                      </div>
                    ))}
                  </div>
                </section>
              </>
            )}
          </div>
        </div>
      </div>
    </main>
  );
}

function MetricCard({
  label,
  amount,
  currency,
  note,
  highlight = false,
}: {
  label: string;
  amount: string | number;
  currency: string;
  note: string;
  highlight?: boolean;
}) {
  const negative = isDecimalNegative(amount);
  return (
    <article
      className={`rounded-2xl border p-5 ${
        highlight
          ? "border-[#cfd8cd] bg-[#f8faf7]"
          : "border-[#e4e8e0] bg-white"
      }`}
    >
      <p className="text-xs font-medium text-[#657469]">{label}</p>
      <p
        className={`mt-2 break-words font-serif text-2xl tabular-nums sm:text-3xl ${
          negative ? "text-[#8c3327]" : "text-[#24382e]"
        }`}
      >
        {formatInrExact(amount, currency)}
      </p>
      <p className="mt-2 text-[11px] leading-relaxed text-[#748077]">{note}</p>
    </article>
  );
}
