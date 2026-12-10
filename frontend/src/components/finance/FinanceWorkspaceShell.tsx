"use client";

import Link from "next/link";
import type { ReactNode } from "react";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import type { FinanceErrorState } from "@/lib/finance/client";

type ActiveFinanceTab =
  | "overview"
  | "profit-loss"
  | "journal-entries"
  | "cashbook"
  | "bankbook"
  | "manual-entry"
  | "fixed-assets";

interface FinanceWorkspaceShellProps {
  activeTab: ActiveFinanceTab;
  title: string;
  subtitle?: ReactNode;
  loading: boolean;
  resolvingProperty: boolean;
  onRefresh: () => void;
  errorState: FinanceErrorState | null;
  children: ReactNode;
}

const FINANCE_SUBNAV: { key: ActiveFinanceTab; href: string; label: string }[] = [
  { key: "overview", href: "/dashboard/finance", label: "Finance Overview" },
  { key: "manual-entry", href: "/dashboard/finance/manual-entry", label: "Record Transactions" },
  { key: "fixed-assets", href: "/dashboard/finance/fixed-assets", label: "Fixed Assets" },
  {
    key: "profit-loss",
    href: "/dashboard/finance/profit-loss",
    label: "Profit & Loss",
  },
  {
    key: "journal-entries",
    href: "/dashboard/finance/journal-entries",
    label: "Journal Entries",
  },
  {
    key: "cashbook",
    href: "/dashboard/finance/cashbook",
    label: "Cashbook",
  },
  {
    key: "bankbook",
    href: "/dashboard/finance/bankbook",
    label: "Bankbook",
  },
];

export function FinanceWorkspaceShell({
  activeTab,
  title,
  subtitle,
  loading,
  resolvingProperty,
  onRefresh,
  errorState,
  children,
}: FinanceWorkspaceShellProps) {
  return (
    <main className="min-h-screen bg-[#f5f6f3] text-[#24382e]">
      <div className="flex min-h-screen flex-col md:flex-row">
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

          <nav
            aria-label="Primary workspace navigation"
            className="flex gap-2 overflow-x-auto px-4 pb-4 md:flex-1 md:flex-col md:px-3 md:pt-7"
          >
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
              {FINANCE_SUBNAV.map((item) => (
                <Link
                  key={item.key}
                  href={item.href}
                  className={`rounded-lg px-3 py-2 text-xs transition ${
                    activeTab === item.key
                      ? "bg-[#294638] font-semibold text-white"
                      : "text-[#59675e] hover:bg-[#f3f5f1]"
                  }`}
                >
                  {item.label}
                </Link>
              ))}
            </div>
          </nav>

          <div className="hidden border-t border-[#e8ebe5] p-5 md:block">
            <p className="text-xs text-[#7a877e]">STAFF WORKSPACE</p>
            <p className="mt-1 text-sm font-medium">Property Finance</p>
          </div>
        </aside>

        <div className="flex min-w-0 flex-1 flex-col">
          <header className="flex flex-wrap items-center justify-between gap-4 border-b border-[#e5e9e2] bg-white px-5 py-5 sm:px-7">
            <div className="min-w-0">
              <div className="flex flex-wrap items-center gap-2 text-xs text-[#7a877e]">
                <Link href="/dashboard/finance" className="hover:underline">
                  ← Back to Finance Overview
                </Link>
                <span>•</span>
                <span>GENERAL LEDGER REPORTING</span>
              </div>
              <h1 className="mt-1 font-serif text-2xl text-[#24382e] sm:text-3xl">
                {title}
              </h1>
              {subtitle && (
                <div className="mt-1 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-[#59675e]">
                  {subtitle}
                </div>
              )}
            </div>

            <div className="flex items-center gap-3">
              <button
                type="button"
                onClick={onRefresh}
                disabled={loading || resolvingProperty}
                className="rounded-full border border-[#dce2d9] bg-white px-4 py-2 text-xs font-medium text-[#294638] transition hover:bg-[#f5f6f3] disabled:opacity-50"
              >
                {loading ? "Refreshing…" : "Refresh"}
              </button>
              <StaffHeader />
            </div>
          </header>

          {/* Compact mobile/tablet finance sub-navigation */}
          <nav
            aria-label="Finance report navigation"
            className="flex gap-2 overflow-x-auto border-b border-[#e5e9e2] bg-white px-4 py-2.5 md:hidden"
          >
            {FINANCE_SUBNAV.map((item) => (
              <Link
                key={item.key}
                href={item.href}
                className={`shrink-0 rounded-full px-3.5 py-1.5 text-xs font-medium transition ${
                  activeTab === item.key
                    ? "bg-[#294638] text-white"
                    : "border border-[#dce2d9] bg-white text-[#435448] hover:bg-[#f5f6f3]"
                }`}
              >
                {item.label}
              </Link>
            ))}
          </nav>

          <div className="mx-auto w-full max-w-7xl space-y-6 px-4 py-6 sm:px-7">
            {errorState ? (
              <section
                role="alert"
                className={`rounded-2xl border p-6 ${
                  errorState.kind === "forbidden"
                    ? "border-[#e6c9c4] bg-[#fdf5f3] text-[#7a2e25]"
                    : "border-[#e5dcd0] bg-white text-[#35463c]"
                }`}
              >
                <h2 className="font-serif text-xl">
                  {errorState.kind === "forbidden"
                    ? "Restricted Finance Access"
                    : errorState.kind === "not_found"
                      ? "Property Report Unavailable"
                      : errorState.kind === "config_or_validation"
                        ? "Accounting Configuration or Filter Issue"
                        : "Unable to Load Finance Data"}
                </h2>
                <p className="mt-2 text-sm leading-relaxed">
                  {errorState.message}
                </p>
                <div className="mt-4 flex flex-wrap gap-3">
                  {errorState.kind === "network" && (
                    <button
                      type="button"
                      onClick={onRefresh}
                      className="rounded-full bg-[#294638] px-4 py-2 text-xs font-semibold text-white hover:bg-[#20382c]"
                    >
                      Retry
                    </button>
                  )}
                  <Link
                    href="/dashboard/finance"
                    className="rounded-full border border-[#d6ddd3] bg-white px-4 py-2 text-xs font-medium text-[#294638] hover:bg-[#f5f6f3]"
                  >
                    Return to Finance Overview
                  </Link>
                </div>
              </section>
            ) : (
              children
            )}
          </div>
        </div>
      </div>
    </main>
  );
}
