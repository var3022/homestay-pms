import { describe, it, before, after } from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import fs from "node:fs";
import path from "node:path";

import { GET as financeDashboardProxy } from "../src/app/api/properties/[propertyId]/finance/dashboard/route.ts";
import { encryptSession } from "../src/lib/auth/session.ts";
import { getSessionCookieName } from "../src/lib/auth/cookies.ts";
import {
  formatInrExact,
  formatIsoDateDisplay,
  getReconciliationChecks,
  hasZeroPeriodActivity,
  isAuthorizedFinanceRole,
  isDecimalNegative,
  isDecimalZero,
  isValidIsoDate,
  isZeroActivityDashboard,
  normalizeDecimalToTwoPlaces,
  validateCustomDateRange,
} from "../src/lib/finance/reporting.ts";

const PROP_A = "11111111-1111-4111-8111-111111111111";
const PROP_B = "22222222-2222-4222-8222-222222222222";

describe("Property Finance Dashboard V1 Frontend & Proxy Test Suite", () => {
  let mockBackend;
  let lastRequestUrl = "";
  let lastAuthHeader = "";
  let mockStatus = 200;
  let mockBody = {};

  before(async () => {
    process.env.PMS_SESSION_SECRET =
      "test-finance-session-secret-at-least-32-chars!!";
    mockBackend = http.createServer((req, res) => {
      lastRequestUrl = req.url || "";
      lastAuthHeader = req.headers.authorization || "";
      res.writeHead(mockStatus, { "Content-Type": "application/json" });
      res.end(JSON.stringify(mockBody));
    });
    await new Promise((resolve) => {
      mockBackend.listen(0, "127.0.0.1", () => {
        const addr = mockBackend.address();
        process.env.PMS_API_BASE_URL = `http://127.0.0.1:${addr.port}`;
        resolve();
      });
    });
  });

  after(async () => {
    await new Promise((resolve) => mockBackend.close(resolve));
  });

  async function makeSessionCookie() {
    const cipher = await encryptSession({
      accessToken: "jwt-fin-token-xyz",
      accessTokenExpiresAt: Date.now() + 900_000,
      refreshToken: "ref-fin-123",
      refreshTokenCookieName: getSessionCookieName(),
      staff: {
        id: "staff-acc-1",
        email: "acc@lavivante.test",
        firstName: "Asha",
        lastName: "Accountant",
      },
      sessionVersion: 1,
    });
    return `${getSessionCookieName()}=${cipher}`;
  }

  it("rejects invalid property UUID with 400 and no-store headers", async () => {
    const req = new Request(
      "http://localhost:3000/api/properties/not-a-uuid/finance/dashboard"
    );
    const res = await financeDashboardProxy(req, {
      params: Promise.resolve({ propertyId: "not-a-uuid" }),
    });
    assert.equal(res.status, 400);
    assert.ok(res.headers.get("Cache-Control")?.includes("no-store"));
  });

  it("rejects invalid preset and malformed date query params with 400", async () => {
    const cookie = await makeSessionCookie();
    const badPresetReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/dashboard?preset=INVALID`,
      { headers: { cookie } }
    );
    const badPresetRes = await financeDashboardProxy(badPresetReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(badPresetRes.status, 400);

    const badDateReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/dashboard?preset=CUSTOM&from=2026-12-01&to=12/31/2026`,
      { headers: { cookie } }
    );
    const badDateRes = await financeDashboardProxy(badDateReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(badDateRes.status, 400);

    const invalidCalendarReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/dashboard?preset=CUSTOM&from=2026-02-28&to=2026-02-30`,
      { headers: { cookie } }
    );
    const invalidCalendarRes = await financeDashboardProxy(invalidCalendarReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(invalidCalendarRes.status, 400);

    const invertedReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/dashboard?preset=CUSTOM&from=2026-12-10&to=2026-12-01`,
      { headers: { cookie } }
    );
    const invertedRes = await financeDashboardProxy(invertedReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(invertedRes.status, 400);
  });

  it("returns 401 when unauthenticated and forwards Bearer JWT + query params when authenticated", async () => {
    const unauthReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/dashboard`
    );
    const unauthRes = await financeDashboardProxy(unauthReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(unauthRes.status, 401);

    const cookie = await makeSessionCookie();
    mockStatus = 200;
    mockBody = { metadata: { propertyId: PROP_A } };
    const authReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/dashboard?preset=CUSTOM&from=2026-11-01&to=2026-11-30&asOf=2026-11-30`,
      { headers: { cookie } }
    );
    const authRes = await financeDashboardProxy(authReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(authRes.status, 200);
    assert.ok(authRes.headers.get("Cache-Control")?.includes("no-store"));
    assert.equal(lastAuthHeader, "Bearer jwt-fin-token-xyz");
    assert.equal(
      lastRequestUrl,
      `/api/v1/properties/${PROP_A}/finance/dashboard?preset=CUSTOM&from=2026-11-01&to=2026-11-30&asOf=2026-11-30`
    );
  });

  it("preserves backend 403, 404, and 400 responses without fallback to another property", async () => {
    const cookie = await makeSessionCookie();
    for (const statusCode of [403, 404, 400]) {
      mockStatus = statusCode;
      mockBody = { message: `Backend ${statusCode}` };
      const req = new Request(
        `http://localhost:3000/api/properties/${PROP_B}/finance/dashboard`,
        { headers: { cookie } }
      );
      const res = await financeDashboardProxy(req, {
        params: Promise.resolve({ propertyId: PROP_B }),
      });
      assert.equal(res.status, statusCode);
      assert.ok(lastRequestUrl.includes(PROP_B));
      assert.ok(res.headers.get("Cache-Control")?.includes("no-store"));
    }
  });

  it("validates role visibility for finance navigation", () => {
    assert.equal(isAuthorizedFinanceRole("SUPER_ADMIN"), true);
    assert.equal(isAuthorizedFinanceRole("PROPERTY_ADMIN"), true);
    assert.equal(isAuthorizedFinanceRole("ACCOUNTANT"), true);
    assert.equal(isAuthorizedFinanceRole("RECEPTIONIST"), false);
    assert.equal(isAuthorizedFinanceRole("VIEWER"), false);
    assert.equal(isAuthorizedFinanceRole(null), false);
  });

  it("validates custom date ranges and ISO calendar dates", () => {
    assert.equal(isValidIsoDate("2026-02-28"), true);
    assert.equal(isValidIsoDate("2026-02-30"), false);
    assert.equal(
      validateCustomDateRange("", "2026-12-01")?.includes("required"),
      true
    );
    assert.equal(
      validateCustomDateRange("2026-12-10", "2026-12-01")?.includes("after"),
      true
    );
    assert.equal(
      validateCustomDateRange("2020-01-01", "2026-12-01")?.includes("exceed"),
      true
    );
    assert.equal(validateCustomDateRange("2026-11-01", "2026-11-30"), null);
    assert.equal(formatIsoDateDisplay("2026-12-07"), "07/12/2026");
  });

  it("formats negative and large BigDecimal amounts accurately without float precision loss", () => {
    assert.equal(normalizeDecimalToTwoPlaces("0"), "0.00");
    assert.equal(normalizeDecimalToTwoPlaces("0.00"), "0.00");
    assert.equal(normalizeDecimalToTwoPlaces("-0.00"), "0.00");
    assert.equal(formatInrExact("0.01"), "₹0.01");
    assert.equal(formatInrExact("1000.00"), "₹1,000.00");
    assert.equal(formatInrExact("-123.45"), "-₹123.45");
    assert.equal(formatInrExact("-1234567.89"), "-₹12,34,567.89");
    assert.equal(
      formatInrExact("123456789012345678.90"),
      "₹1,23,45,67,89,01,23,45,678.90"
    );
    assert.equal(
      formatInrExact("-123456789012345678.90"),
      "-₹1,23,45,67,89,01,23,45,678.90"
    );
    assert.equal(isDecimalNegative("-123.45"), true);
    assert.equal(isDecimalNegative("0.00"), false);
    assert.equal(isDecimalZero("0.00"), true);
    assert.equal(formatInrExact(null), "Unavailable");
    assert.equal(formatInrExact("malformed"), "Unavailable");
  });

  it("detects genuine zero-activity dashboard and independent reconciliation mismatches", () => {
    const zeroPayload = {
      metadata: {
        propertyId: PROP_A,
        propertyName: "La Vivante Homestay",
        currency: "INR",
        propertyTimezone: "Asia/Kolkata",
        preset: "THIS_MONTH",
        from: "2026-12-01",
        to: "2026-12-07",
        asOf: "2026-12-07",
      },
      periodMetrics: {
        roomRevenue: "0.00",
        totalOperatingRevenue: "0.00",
        operatingExpensesExcludingDepreciation: "0.00",
        depreciationExpense: "0.00",
        operatingResultBeforeDepreciation: "0.00",
        netAccountingProfit: "0.00",
      },
      asOfBalances: {
        cash: "0.00",
        bank: "0.00",
        paymentGatewayClearing: "0.00",
        guestAr: "0.00",
        unappliedGuestAdvances: "0.00",
        accountsPayable: "0.00",
        ownerCapitalContributions: "0.00",
        fixedAssetGrossCost: "0.00",
        accumulatedDepreciation: "0.00",
        fixedAssetNetBookValue: "0.00",
        totalAssets: "0.00",
        totalLiabilities: "0.00",
        equityAccountsBalance: "0.00",
        unclosedNetEarningsAsOf: "0.00",
      },
      reconciliation: {
        periodDebitTotal: "0.00",
        periodCreditTotal: "0.00",
        asOfDebitTotal: "0.00",
        asOfCreditTotal: "0.00",
        trialBalanceDifference: "0.00",
        trialBalanceBalanced: true,
        balanceSheetEquationDifference: "0.00",
        balanceSheetBalanced: true,
        guestArSubledgerDifference: "0.00",
        guestArSubledgerReconciled: true,
        unappliedAdvancesSubledgerDifference: "0.00",
        unappliedAdvancesSubledgerReconciled: true,
      },
    };
    assert.equal(isZeroActivityDashboard(zeroPayload), true);
    assert.equal(hasZeroPeriodActivity(zeroPayload), true);
    assert.equal(
      getReconciliationChecks(zeroPayload.reconciliation).every((c) => c.passed && c.status === "Balanced"),
      true
    );

    // Zero period activity with nonzero owner capital / bank must NOT be classified as no recorded balances
    const capitalOnlyPayload = {
      ...zeroPayload,
      asOfBalances: {
        ...zeroPayload.asOfBalances,
        bank: "50000.00",
        ownerCapitalContributions: "50000.00",
        totalAssets: "50000.00",
        equityAccountsBalance: "50000.00",
      },
      reconciliation: {
        ...zeroPayload.reconciliation,
        asOfDebitTotal: "50000.00",
        asOfCreditTotal: "50000.00",
      },
    };
    assert.equal(isZeroActivityDashboard(capitalOnlyPayload), false);
    assert.equal(hasZeroPeriodActivity(capitalOnlyPayload), true);

    // Missing reconciliation fields fail closed as Unavailable rather than Balanced
    const missingRecon = getReconciliationChecks({
      ...zeroPayload.reconciliation,
      guestArSubledgerReconciled: undefined,
    });
    assert.equal(missingRecon.find((c) => c.key === "guestArSubledger")?.passed, false);
    assert.equal(missingRecon.find((c) => c.key === "guestArSubledger")?.status, "Unavailable");

    const mismatched = getReconciliationChecks({
      ...zeroPayload.reconciliation,
      trialBalanceDifference: "10.00",
      trialBalanceBalanced: false,
      guestArSubledgerDifference: "250.00",
      guestArSubledgerReconciled: false,
      unappliedAdvancesSubledgerDifference: "-150.00",
      unappliedAdvancesSubledgerReconciled: false,
    });
    assert.equal(mismatched.find((c) => c.key === "trialBalance")?.passed, false);
    assert.equal(
      formatInrExact(mismatched.find((c) => c.key === "guestArSubledger")?.difference),
      "₹250.00"
    );
    assert.equal(
      formatInrExact(
        mismatched.find((c) => c.key === "unappliedAdvancesSubledger")?.difference
      ),
      "-₹150.00"
    );
  });

  it("enforces stale-response protection, no client-side profit recomputation, and no arbitrary property query switching", () => {
    const pageSrc = fs.readFileSync(
      path.resolve("src/app/dashboard/finance/page.tsx"),
      "utf8"
    );
    assert.ok(pageSrc.includes("requestSeqRef"));
    assert.ok(pageSrc.includes("AbortController"));
    assert.equal(pageSrc.includes("searchParams.get(\"propertyId\")"), false);
    assert.equal(pageSrc.includes("ROI"), false);
  });
});
