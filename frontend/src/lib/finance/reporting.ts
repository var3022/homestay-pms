export type FinanceDashboardPreset =
  | "TODAY"
  | "THIS_MONTH"
  | "LAST_MONTH"
  | "CUSTOM";

export type AuthorizedFinanceRole =
  | "SUPER_ADMIN"
  | "PROPERTY_ADMIN"
  | "ACCOUNTANT";

export const AUTHORIZED_FINANCE_ROLES: ReadonlySet<string> = new Set([
  "SUPER_ADMIN",
  "PROPERTY_ADMIN",
  "ACCOUNTANT",
]);

export function isAuthorizedFinanceRole(role: string | null | undefined): boolean {
  if (!role) return false;
  return AUTHORIZED_FINANCE_ROLES.has(role.trim().toUpperCase());
}

/**
 * Exact monetary representation as returned by Spring Boot Jackson BigDecimal serialization
 * (either decimal string or JSON number). Never use binary float arithmetic on these values.
 */
export type DecimalAmount = string | number;

export interface FinanceDashboardMetadata {
  propertyId: string;
  propertyName: string;
  currency: string;
  propertyTimezone: string;
  preset: FinanceDashboardPreset;
  from: string;
  to: string;
  asOf: string;
}

export interface FinancePeriodMetrics {
  roomRevenue: DecimalAmount;
  totalOperatingRevenue: DecimalAmount;
  operatingExpensesExcludingDepreciation: DecimalAmount;
  depreciationExpense: DecimalAmount;
  operatingResultBeforeDepreciation: DecimalAmount;
  netAccountingProfit: DecimalAmount;
}

export interface FinanceAsOfBalances {
  cash: DecimalAmount;
  bank: DecimalAmount;
  paymentGatewayClearing: DecimalAmount;
  guestAr: DecimalAmount;
  unappliedGuestAdvances: DecimalAmount;
  accountsPayable: DecimalAmount;
  ownerCapitalContributions: DecimalAmount;
  fixedAssetGrossCost: DecimalAmount;
  accumulatedDepreciation: DecimalAmount;
  fixedAssetNetBookValue: DecimalAmount;
  totalAssets: DecimalAmount;
  totalLiabilities: DecimalAmount;
  equityAccountsBalance: DecimalAmount;
  unclosedNetEarningsAsOf: DecimalAmount;
}

export interface FinanceReconciliation {
  periodDebitTotal: DecimalAmount;
  periodCreditTotal: DecimalAmount;
  asOfDebitTotal: DecimalAmount;
  asOfCreditTotal: DecimalAmount;
  trialBalanceDifference: DecimalAmount;
  trialBalanceBalanced: boolean;
  balanceSheetEquationDifference: DecimalAmount;
  balanceSheetBalanced: boolean;
  guestArSubledgerDifference: DecimalAmount;
  guestArSubledgerReconciled: boolean;
  unappliedAdvancesSubledgerDifference: DecimalAmount;
  unappliedAdvancesSubledgerReconciled: boolean;
}

export interface FinanceDashboardResponse {
  metadata: FinanceDashboardMetadata;
  periodMetrics: FinancePeriodMetrics;
  asOfBalances: FinanceAsOfBalances;
  reconciliation: FinanceReconciliation;
}

export interface FinanceProfitLossMetadata {
  propertyId: string;
  propertyName: string;
  currency: string;
  propertyTimezone: string;
  from: string;
  to: string;
}

export interface FinanceProfitLossAccountLine {
  accountId: string;
  accountCode: string;
  accountName: string;
  accountCategory: string;
  standardMappingCode: string | null;
  contra: boolean;
  active: boolean;
  netAmount: DecimalAmount;
}

export interface FinanceProfitLossResponse {
  metadata: FinanceProfitLossMetadata;
  revenueAccounts: FinanceProfitLossAccountLine[];
  totalRevenue: DecimalAmount;
  operatingExpenseAccounts: FinanceProfitLossAccountLine[];
  operatingExpensesExcludingDepreciation: DecimalAmount;
  depreciationAccounts: FinanceProfitLossAccountLine[];
  depreciationExpense: DecimalAmount;
  totalExpenses: DecimalAmount;
  operatingResultBeforeDepreciation: DecimalAmount;
  netAccountingProfit: DecimalAmount;
}

export interface FinanceJournalEntriesMetadata {
  propertyId: string;
  propertyName: string;
  currency: string;
  propertyTimezone: string;
  from: string;
  to: string;
  accountCode: string | null;
}

export interface FinanceJournalLineItem {
  id: string;
  lineNumber: number;
  accountId: string;
  accountCode: string;
  accountName: string;
  accountType: string;
  debitAmount: DecimalAmount;
  creditAmount: DecimalAmount;
  description: string | null;
  reservationId: string | null;
  guestId: string | null;
  entityType: string | null;
  entityId: string | null;
}

export interface FinanceJournalEntryItem {
  id: string;
  entryNumber: string;
  accountingDate: string;
  transactionDate: string;
  entryType: string;
  status: string;
  currency: string;
  description: string;
  reference: string | null;
  sourceType: string | null;
  sourceId: string | null;
  totalAmount: DecimalAmount;
  reversalOfEntryId: string | null;
  reversedByEntryId: string | null;
  lines: FinanceJournalLineItem[];
}

export interface FinanceJournalEntriesResponse {
  metadata: FinanceJournalEntriesMetadata;
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  hasPrevious: boolean;
  entries: FinanceJournalEntryItem[];
}

export interface FinanceAccountBookMetadata {
  propertyId: string;
  propertyName: string;
  currency: string;
  propertyTimezone: string;
  bookType: "CASH" | "BANK" | string;
  accountId: string;
  accountCode: string;
  accountName: string;
  standardMappingCode: string;
  from: string;
  to: string;
}

export interface FinanceAccountBookSummary {
  openingBalance: DecimalAmount;
  periodDebitTotal: DecimalAmount;
  periodCreditTotal: DecimalAmount;
  periodNetMovement: DecimalAmount;
  closingBalance: DecimalAmount;
}

export interface FinanceAccountBookMovementItem {
  journalEntryId: string;
  journalLineId: string;
  entryNumber: string;
  accountingDate: string;
  transactionDate: string;
  lineNumber: number;
  entryType: string;
  entryStatus: string;
  debitAmount: DecimalAmount;
  creditAmount: DecimalAmount;
  signedMovement: DecimalAmount;
  runningBalance: DecimalAmount;
  journalDescription: string;
  lineDescription: string | null;
  reference: string | null;
  sourceType: string | null;
  sourceId: string | null;
  reversalOfEntryId: string | null;
  reversedByEntryId: string | null;
  reservationId: string | null;
  guestId: string | null;
}

export interface FinanceAccountBookResponse {
  metadata: FinanceAccountBookMetadata;
  summary: FinanceAccountBookSummary;
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
  hasNext: boolean;
  hasPrevious: boolean;
  movements: FinanceAccountBookMovementItem[];
}

const ISO_DATE_REGEX = /^\d{4}-\d{2}-\d{2}$/;
const MAX_CUSTOM_RANGE_DAYS = 1830;

export function isValidIsoDate(value: string): boolean {
  if (!ISO_DATE_REGEX.test(value.trim())) return false;
  const [y, m, d] = value.trim().split("-").map(Number);
  const dt = new Date(Date.UTC(y, m - 1, d));
  return (
    dt.getUTCFullYear() === y &&
    dt.getUTCMonth() === m - 1 &&
    dt.getUTCDate() === d
  );
}

export function validateCustomDateRange(
  from: string,
  to: string
): string | null {
  if (!from.trim() || !to.trim()) {
    return "Both 'From' and 'To' dates are required for a custom range.";
  }
  if (!isValidIsoDate(from) || !isValidIsoDate(to)) {
    return "Dates must be valid calendar dates in YYYY-MM-DD format.";
  }
  if (from.trim() > to.trim()) {
    return "'From' date cannot be after 'To' date.";
  }
  const [fy, fm, fd] = from.trim().split("-").map(Number);
  const [ty, tm, td] = to.trim().split("-").map(Number);
  const days = Math.round(
    (Date.UTC(ty, tm - 1, td) - Date.UTC(fy, fm - 1, fd)) / 86_400_000
  );
  if (days > MAX_CUSTOM_RANGE_DAYS) {
    return `Custom date range cannot exceed ${MAX_CUSTOM_RANGE_DAYS} days.`;
  }
  return null;
}

/**
 * Normalizes a BigDecimal-compatible string or number into an exact signed 2-decimal string
 * without binary floating-point rounding drift.
 */
export function normalizeDecimalToTwoPlaces(
  raw: DecimalAmount | null | undefined
): string | null {
  if (raw === null || raw === undefined) return null;
  if (typeof raw === "number") {
    if (!Number.isFinite(raw) || Math.abs(raw) > 90_071_992_547_409.91) {
      return null;
    }
  }
  const str = typeof raw === "number" ? String(raw) : raw.trim();
  if (!str) return null;

  const match = /^([+-])?(\d+)(?:\.(\d+))?$/.exec(str);
  if (!match) return null;

  const sign = match[1] === "-" ? "-" : "";
  const intPartRaw = match[2].replace(/^0+(?=\d)/, "");
  const fracRaw = match[3] ?? "";

  if (fracRaw.length <= 2) {
    const fracPadded = fracRaw.padEnd(2, "0");
    const isZero = intPartRaw === "0" && fracPadded === "00";
    return `${isZero ? "" : sign}${intPartRaw}.${fracPadded}`;
  }

  // Exact BigInt half-up rounding if > 2 decimal digits arrive
  const scaledStr = `${intPartRaw}${fracRaw.slice(0, 2)}`;
  let cents = BigInt(scaledStr);
  const nextDigit = Number(fracRaw[2]);
  if (nextDigit >= 5) {
    cents += BigInt(1);
  }
  const intOut = (cents / BigInt(100)).toString();
  const fracOut = (cents % BigInt(100)).toString().padStart(2, "0");
  const isZero = intOut === "0" && fracOut === "00";
  return `${isZero ? "" : sign}${intOut}.${fracOut}`;
}

function formatIndianGrouping(intDigits: string): string {
  if (intDigits.length <= 3) return intDigits;
  const lastThree = intDigits.slice(-3);
  const rest = intDigits.slice(0, -3);
  const groupedRest = rest.replace(/\B(?=(\d{2})+(?!\d))/g, ",");
  return `${groupedRest},${lastThree}`;
}

/**
 * Formats an exact decimal amount as INR (e.g., "₹12,34,567.89" or "-₹123.45")
 * using string/BigInt digits only so large values and two-decimal precision are never lost.
 */
export function formatInrExact(
  raw: DecimalAmount | null | undefined,
  currency = "INR"
): string {
  const normalized = normalizeDecimalToTwoPlaces(raw);
  if (normalized === null) return "Unavailable";

  const negative = normalized.startsWith("-");
  const unsigned = negative ? normalized.slice(1) : normalized;
  const [intPart, fracPart] = unsigned.split(".");
  const grouped = formatIndianGrouping(intPart);
  const prefix = currency === "INR" ? "₹" : `${currency} `;
  return `${negative ? "-" : ""}${prefix}${grouped}.${fracPart}`;
}

export function isDecimalZero(raw: DecimalAmount | null | undefined): boolean {
  const normalized = normalizeDecimalToTwoPlaces(raw);
  return normalized === "0.00";
}

export function isDecimalNegative(raw: DecimalAmount | null | undefined): boolean {
  const normalized = normalizeDecimalToTwoPlaces(raw);
  return normalized !== null && normalized.startsWith("-");
}

export function isZeroActivityDashboard(data: FinanceDashboardResponse): boolean {
  const { periodMetrics, asOfBalances, reconciliation } = data;
  return (
    isDecimalZero(periodMetrics.roomRevenue) &&
    isDecimalZero(periodMetrics.totalOperatingRevenue) &&
    isDecimalZero(periodMetrics.operatingExpensesExcludingDepreciation) &&
    isDecimalZero(periodMetrics.depreciationExpense) &&
    isDecimalZero(asOfBalances.cash) &&
    isDecimalZero(asOfBalances.bank) &&
    isDecimalZero(asOfBalances.paymentGatewayClearing) &&
    isDecimalZero(asOfBalances.guestAr) &&
    isDecimalZero(asOfBalances.unappliedGuestAdvances) &&
    isDecimalZero(asOfBalances.accountsPayable) &&
    isDecimalZero(asOfBalances.ownerCapitalContributions) &&
    isDecimalZero(asOfBalances.fixedAssetGrossCost) &&
    isDecimalZero(reconciliation.asOfDebitTotal) &&
    isDecimalZero(reconciliation.asOfCreditTotal)
  );
}

export function hasZeroPeriodActivity(data: FinanceDashboardResponse): boolean {
  const { periodMetrics, reconciliation } = data;
  return (
    isDecimalZero(periodMetrics.roomRevenue) &&
    isDecimalZero(periodMetrics.totalOperatingRevenue) &&
    isDecimalZero(periodMetrics.operatingExpensesExcludingDepreciation) &&
    isDecimalZero(periodMetrics.depreciationExpense) &&
    isDecimalZero(reconciliation.periodDebitTotal) &&
    isDecimalZero(reconciliation.periodCreditTotal)
  );
}

export interface ReconciliationCheckItem {
  key: "trialBalance" | "balanceSheet" | "guestArSubledger" | "unappliedAdvancesSubledger";
  label: string;
  passed: boolean;
  status: "Balanced" | "Mismatch" | "Unavailable";
  difference: DecimalAmount | null | undefined;
  detail: string;
}

function buildCheckItem(
  key: ReconciliationCheckItem["key"],
  label: string,
  flag: unknown,
  difference: DecimalAmount | null | undefined,
  okDetail: string,
  failDetail: string
): ReconciliationCheckItem {
  const validFlag = typeof flag === "boolean";
  const validDiff = normalizeDecimalToTwoPlaces(difference) !== null;
  if (!validFlag || !validDiff) {
    return {
      key,
      label,
      passed: false,
      status: "Unavailable",
      difference,
      detail: "Reconciliation status unavailable from backend response.",
    };
  }
  return {
    key,
    label,
    passed: flag,
    status: flag ? "Balanced" : "Mismatch",
    difference,
    detail: flag ? okDetail : failDetail,
  };
}

export function getReconciliationChecks(
  reconciliation: FinanceReconciliation
): ReconciliationCheckItem[] {
  return [
    buildCheckItem(
      "trialBalance",
      "General Ledger Trial Balance",
      reconciliation.trialBalanceBalanced,
      reconciliation.trialBalanceDifference,
      "Period and as-of posted debits equal credits.",
      "Posted debits and credits do not balance."
    ),
    buildCheckItem(
      "balanceSheet",
      "Balance Sheet Equation",
      reconciliation.balanceSheetBalanced,
      reconciliation.balanceSheetEquationDifference,
      "Assets equal Liabilities + Equity + Unclosed Earnings.",
      "Assets differ from Liabilities + Equity + Unclosed Earnings."
    ),
    buildCheckItem(
      "guestArSubledger",
      "Guest AR Subledger (V17/V18/V24 vs GL 1100)",
      reconciliation.guestArSubledgerReconciled,
      reconciliation.guestArSubledgerDifference,
      "GL Account 1100 matches earned charges less applications and AR collections.",
      "GL Account 1100 differs from guest AR subledger records (e.g. direct GL adjustment)."
    ),
    buildCheckItem(
      "unappliedAdvancesSubledger",
      "Guest Advance Subledger (V16/V18 vs GL 2100)",
      reconciliation.unappliedAdvancesSubledgerReconciled,
      reconciliation.unappliedAdvancesSubledgerDifference,
      "GL Account 2100 matches advance receipts less deposit applications.",
      "GL Account 2100 differs from advance receipt subledger records."
    ),
  ];
}

export function formatIsoDateDisplay(iso: string): string {
  if (!ISO_DATE_REGEX.test(iso)) return iso;
  const [y, m, d] = iso.split("-");
  return `${d}/${m}/${y}`;
}

export const DEFAULT_JOURNAL_PAGE_SIZE = 25;
export const DEFAULT_ACCOUNT_BOOK_PAGE_SIZE = 50;
export const MAX_JOURNAL_PAGE_SIZE = 100;
export const JOURNAL_PAGE_SIZE_OPTIONS = [10, 25, 50, 100] as const;

export function getIstTodayIso(
  now = new Date(),
  timeZone = "Asia/Kolkata"
): string {
  const safeZone = timeZone && timeZone.trim() ? timeZone.trim() : "Asia/Kolkata";
  try {
    return new Intl.DateTimeFormat("en-CA", {
      timeZone: safeZone,
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
    }).format(now);
  } catch {
    return new Intl.DateTimeFormat("en-CA", {
      timeZone: "Asia/Kolkata",
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
    }).format(now);
  }
}

export function resolvePresetDateRange(
  preset: Exclude<FinanceDashboardPreset, "CUSTOM">,
  now = new Date(),
  timeZone = "Asia/Kolkata"
): { from: string; to: string } {
  const today = getIstTodayIso(now, timeZone);
  if (preset === "TODAY") {
    return { from: today, to: today };
  }
  const [y, m] = today.split("-").map(Number);
  if (preset === "THIS_MONTH") {
    return {
      from: `${String(y).padStart(4, "0")}-${String(m).padStart(2, "0")}-01`,
      to: today,
    };
  }
  const prevYear = m === 1 ? y - 1 : y;
  const prevMonth = m === 1 ? 12 : m - 1;
  const lastDay = new Date(Date.UTC(prevYear, prevMonth, 0)).getUTCDate();
  const ym = `${String(prevYear).padStart(4, "0")}-${String(prevMonth).padStart(2, "0")}`;
  return {
    from: `${ym}-01`,
    to: `${ym}-${String(lastDay).padStart(2, "0")}`,
  };
}

export function parseStrictIntParam(
  raw: string | null
): number | null | "invalid" {
  if (raw === null || raw.trim() === "") return null;
  const trimmed = raw.trim();
  if (!/^-?\d+$/.test(trimmed)) return "invalid";
  const parsed = Number(trimmed);
  if (!Number.isSafeInteger(parsed)) return "invalid";
  return parsed;
}

export function validateJournalPagination(
  pageRaw: string | null,
  sizeRaw: string | null
): { page: number | null; size: number | null; error: string | null } {
  const page = parseStrictIntParam(pageRaw);
  if (page === "invalid" || (page !== null && page < 0)) {
    return {
      page: null,
      size: null,
      error: "Parameter 'page' must be a non-negative integer.",
    };
  }

  const size = parseStrictIntParam(sizeRaw);
  if (
    size === "invalid" ||
    (size !== null && (size < 1 || size > MAX_JOURNAL_PAGE_SIZE))
  ) {
    return {
      page: null,
      size: null,
      error: `Parameter 'size' must be an integer between 1 and ${MAX_JOURNAL_PAGE_SIZE}.`,
    };
  }

  return { page, size, error: null };
}

export function isZeroActivityProfitLoss(data: FinanceProfitLossResponse): boolean {
  const hasNonZeroLine = (lines: FinanceProfitLossAccountLine[]) =>
    lines.some((l) => !isDecimalZero(l.netAmount));
  return (
    isDecimalZero(data.totalRevenue) &&
    isDecimalZero(data.operatingExpensesExcludingDepreciation) &&
    isDecimalZero(data.depreciationExpense) &&
    isDecimalZero(data.totalExpenses) &&
    isDecimalZero(data.netAccountingProfit) &&
    !hasNonZeroLine(data.revenueAccounts) &&
    !hasNonZeroLine(data.operatingExpenseAccounts) &&
    !hasNonZeroLine(data.depreciationAccounts)
  );
}

export interface JournalPaginationDisplay {
  status: "ok" | "empty" | "out_of_range";
  isOutOfRange: boolean;
  lastPageIndex: number;
  summaryText: string;
}

export function describePaginatedItems(
  page: number,
  totalPages: number,
  totalElements: number,
  singularLabel: string,
  pluralLabel: string
): JournalPaginationDisplay {
  const safePage = Number.isFinite(page) && page >= 0 ? Math.trunc(page) : 0;
  const safeTotalPages =
    Number.isFinite(totalPages) && totalPages > 0 ? Math.trunc(totalPages) : 0;
  const safeTotalElements =
    Number.isFinite(totalElements) && totalElements > 0
      ? Math.trunc(totalElements)
      : 0;
  const itemWord = safeTotalElements === 1 ? singularLabel : pluralLabel;

  if (safeTotalPages === 0 || safeTotalElements === 0) {
    return {
      status: "empty",
      isOutOfRange: false,
      lastPageIndex: 0,
      summaryText: `0 total matching ${pluralLabel}`,
    };
  }

  if (safePage >= safeTotalPages) {
    const pageWord = safeTotalPages === 1 ? "page" : "pages";
    return {
      status: "out_of_range",
      isOutOfRange: true,
      lastPageIndex: safeTotalPages - 1,
      summaryText: `Requested page is outside the available range (${safeTotalPages} available ${pageWord} • ${safeTotalElements} total matching ${itemWord})`,
    };
  }

  return {
    status: "ok",
    isOutOfRange: false,
    lastPageIndex: safeTotalPages - 1,
    summaryText: `Showing page ${safePage + 1} of ${safeTotalPages} • ${safeTotalElements} total matching ${itemWord}`,
  };
}

export function describeJournalPagination(
  page: number,
  totalPages: number,
  totalElements: number
): JournalPaginationDisplay {
  return describePaginatedItems(page, totalPages, totalElements, "entry", "entries");
}

export function describeAccountBookPagination(
  page: number,
  totalPages: number,
  totalElements: number
): JournalPaginationDisplay {
  return describePaginatedItems(page, totalPages, totalElements, "movement", "movements");
}
