import { describe, it, before, after } from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import fs from "node:fs";
import path from "node:path";

import { GET as profitLossProxy } from "../src/app/api/properties/[propertyId]/finance/profit-loss/route.ts";
import { GET as journalEntriesProxy } from "../src/app/api/properties/[propertyId]/finance/journal-entries/route.ts";
import { encryptSession } from "../src/lib/auth/session.ts";
import { getSessionCookieName } from "../src/lib/auth/cookies.ts";
import {
  describeJournalPagination,
  formatInrExact,
  isZeroActivityProfitLoss,
  resolvePresetDateRange,
  validateJournalPagination,
} from "../src/lib/finance/reporting.ts";

const PROP_A = "11111111-1111-4111-8111-111111111111";
const PROP_B = "22222222-2222-4222-8222-222222222222";

describe("Finance Profit & Loss and Journal Drill-Down Frontend V1 Suite", () => {
  let mockBackend;
  let lastRequestUrl = "";
  let lastAuthHeader = "";
  let mockStatus = 200;
  let mockBody = {};

  before(async () => {
    process.env.PMS_SESSION_SECRET =
      "test-finance-20d-session-secret-at-least-32-chars!";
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
      accessToken: "jwt-pl-20d-token",
      accessTokenExpiresAt: Date.now() + 900_000,
      refreshToken: "ref-pl-20d",
      refreshTokenCookieName: getSessionCookieName(),
      staff: {
        id: "staff-acc-20d",
        email: "acc20d@lavivante.test",
        firstName: "Asha",
        lastName: "Accountant",
      },
      sessionVersion: 1,
    });
    return `${getSessionCookieName()}=${cipher}`;
  }

  it("rejects invalid property UUID on both P&L and journal proxies with 400 and no-store", async () => {
    for (const [fn, suffix] of [
      [profitLossProxy, "profit-loss?from=2026-12-01&to=2026-12-07"],
      [journalEntriesProxy, "journal-entries?from=2026-12-01&to=2026-12-07"],
    ]) {
      const req = new Request(
        `http://localhost:3000/api/properties/bad-uuid/finance/${suffix}`
      );
      const res = await fn(req, {
        params: Promise.resolve({ propertyId: "bad-uuid" }),
      });
      assert.equal(res.status, 400);
      assert.ok(res.headers.get("Cache-Control")?.includes("no-store"));
    }
  });

  it("rejects missing, invalid, inverted, and >1830-day date ranges on both proxies", async () => {
    const cookie = await makeSessionCookie();
    const badQueries = [
      "from=2026-12-01",
      "from=2026-02-30&to=2026-03-01",
      "from=2026-12-10&to=2026-12-01",
      "from=2020-01-01&to=2026-12-01",
    ];
    for (const q of badQueries) {
      for (const [fn, endpoint] of [
        [profitLossProxy, "profit-loss"],
        [journalEntriesProxy, "journal-entries"],
      ]) {
        const req = new Request(
          `http://localhost:3000/api/properties/${PROP_A}/finance/${endpoint}?${q}`,
          { headers: { cookie } }
        );
        const res = await fn(req, {
          params: Promise.resolve({ propertyId: PROP_A }),
        });
        assert.equal(res.status, 400, `Expected 400 for ${endpoint}?${q}`);
      }
    }
  });

  it("rejects invalid page and size parameters on journal-entries proxy with 400", async () => {
    const cookie = await makeSessionCookie();
    const badPaginations = [
      "page=-1&size=25",
      "page=abc&size=25",
      "page=1.5&size=25",
      "page=0&size=0",
      "page=0&size=-5",
      "page=0&size=101",
      "page=0&size=xyz",
    ];
    for (const pag of badPaginations) {
      const req = new Request(
        `http://localhost:3000/api/properties/${PROP_A}/finance/journal-entries?from=2026-12-01&to=2026-12-07&${pag}`,
        { headers: { cookie } }
      );
      const res = await journalEntriesProxy(req, {
        params: Promise.resolve({ propertyId: PROP_A }),
      });
      assert.equal(res.status, 400, `Expected 400 for ${pag}`);
    }
  });

  it("rejects duplicate conflicting query parameters on both proxies with 400", async () => {
    const cookie = await makeSessionCookie();
    const dupPlReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/profit-loss?from=2026-12-01&from=2026-12-10&to=2026-12-07`,
      { headers: { cookie } }
    );
    const dupPlRes = await profitLossProxy(dupPlReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(dupPlRes.status, 400);

    for (const q of [
      "from=2026-12-01&to=2026-12-07&page=0&page=-1",
      "from=2026-12-01&to=2026-12-07&size=25&size=101",
      "from=2026-12-01&to=2026-12-07&accountCode=4000&accountCode=5020",
    ]) {
      const req = new Request(
        `http://localhost:3000/api/properties/${PROP_A}/finance/journal-entries?${q}`,
        { headers: { cookie } }
      );
      const res = await journalEntriesProxy(req, {
        params: Promise.resolve({ propertyId: PROP_A }),
      });
      assert.equal(res.status, 400, `Expected 400 for duplicate param in ${q}`);
    }
  });

  it("forwards scoped P&L and journal queries with Bearer token and safe accountCode encoding", async () => {
    const cookie = await makeSessionCookie();
    mockStatus = 200;
    mockBody = { ok: true };

    const plReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/profit-loss?from=2026-12-01&to=2026-12-07`,
      { headers: { cookie } }
    );
    const plRes = await profitLossProxy(plReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(plRes.status, 200);
    assert.equal(lastAuthHeader, "Bearer jwt-pl-20d-token");
    assert.equal(
      lastRequestUrl,
      `/api/v1/properties/${PROP_A}/finance/profit-loss?from=2026-12-01&to=2026-12-07`
    );

    const jeReq = new Request(
      `http://localhost:3000/api/properties/${PROP_B}/finance/journal-entries?from=2026-12-01&to=2026-12-07&accountCode=4000%2FA&page=2&size=50`,
      { headers: { cookie } }
    );
    const jeRes = await journalEntriesProxy(jeReq, {
      params: Promise.resolve({ propertyId: PROP_B }),
    });
    assert.equal(jeRes.status, 200);
    assert.equal(
      lastRequestUrl,
      `/api/v1/properties/${PROP_B}/finance/journal-entries?from=2026-12-01&to=2026-12-07&accountCode=4000%2FA&page=2&size=50`
    );
  });

  it("preserves backend 401/403/404/500 responses and rejects unauthenticated requests", async () => {
    const unauthReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/profit-loss?from=2026-12-01&to=2026-12-07`
    );
    const unauthRes = await profitLossProxy(unauthReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(unauthRes.status, 401);

    const cookie = await makeSessionCookie();
    for (const statusCode of [403, 404, 500]) {
      mockStatus = statusCode;
      mockBody = { message: `Backend ${statusCode}` };
      const req = new Request(
        `http://localhost:3000/api/properties/${PROP_A}/finance/journal-entries?from=2026-12-01&to=2026-12-07`,
        { headers: { cookie } }
      );
      const res = await journalEntriesProxy(req, {
        params: Promise.resolve({ propertyId: PROP_A }),
      });
      assert.equal(res.status, statusCode);
      assert.ok(res.headers.get("Cache-Control")?.includes("no-store"));
    }
    mockStatus = 200;
  });

  it("computes preset date ranges, pagination validation, exact INR formatting, and zero-activity P&L checks", () => {
    const janDate = new Date("2026-01-15T10:00:00Z");
    assert.deepEqual(resolvePresetDateRange("TODAY", janDate), {
      from: "2026-01-15",
      to: "2026-01-15",
    });
    assert.deepEqual(resolvePresetDateRange("THIS_MONTH", janDate), {
      from: "2026-01-01",
      to: "2026-01-15",
    });
    assert.deepEqual(resolvePresetDateRange("LAST_MONTH", janDate), {
      from: "2025-12-01",
      to: "2025-12-31",
    });

    assert.equal(validateJournalPagination("0", "25").error, null);
    assert.ok(validateJournalPagination("-1", "25").error);
    assert.ok(validateJournalPagination("0", "101").error);

    assert.equal(formatInrExact("999999999.99"), "₹99,99,99,999.99");
    assert.equal(
      formatInrExact("99999999999999999.99"),
      "₹99,99,99,99,99,99,99,999.99"
    );
    assert.equal(formatInrExact("-3000.00"), "-₹3,000.00");
    assert.equal(formatInrExact(Number.NaN), "Unavailable");
    assert.equal(formatInrExact(Number.POSITIVE_INFINITY), "Unavailable");
    assert.equal(formatInrExact(90_071_992_547_410), "Unavailable");
    assert.equal(formatInrExact(null), "Unavailable");

    // Timezone-aware preset resolution and leap-day validation
    const boundaryUtc = new Date("2026-12-01T02:00:00Z"); // Dec 1 in IST, Nov 30 in UTC-5
    assert.deepEqual(
      resolvePresetDateRange("TODAY", boundaryUtc, "Asia/Kolkata"),
      { from: "2026-12-01", to: "2026-12-01" }
    );
    assert.deepEqual(
      resolvePresetDateRange("TODAY", boundaryUtc, "America/New_York"),
      { from: "2026-11-30", to: "2026-11-30" }
    );

    const zeroPl = {
      metadata: {
        propertyId: PROP_A,
        propertyName: "La Vivante",
        currency: "INR",
        propertyTimezone: "Asia/Kolkata",
        from: "2026-12-01",
        to: "2026-12-07",
      },
      revenueAccounts: [
        {
          accountId: "a1",
          accountCode: "4000",
          accountName: "Room Revenue",
          accountCategory: "ROOM_REVENUE",
          standardMappingCode: "USALI_ROOM_REV",
          contra: false,
          active: true,
          netAmount: "0.00",
        },
      ],
      totalRevenue: "0.00",
      operatingExpenseAccounts: [],
      operatingExpensesExcludingDepreciation: "0.00",
      depreciationAccounts: [],
      depreciationExpense: "0.00",
      totalExpenses: "0.00",
      operatingResultBeforeDepreciation: "0.00",
      netAccountingProfit: "0.00",
    };
    assert.equal(isZeroActivityProfitLoss(zeroPl), true);

    const nonZeroPl = {
      ...zeroPl,
      totalRevenue: "-500.00",
      netAccountingProfit: "-500.00",
    };
    assert.equal(isZeroActivityProfitLoss(nonZeroPl), false);
  });

  it("enforces stale-response guards, navigation links, full-line journal context, and no direct backend URLs in UI", () => {
    const plPage = fs.readFileSync(
      path.resolve("src/app/dashboard/finance/profit-loss/page.tsx"),
      "utf8"
    );
    const jePage = fs.readFileSync(
      path.resolve("src/app/dashboard/finance/journal-entries/page.tsx"),
      "utf8"
    );
    const dashPage = fs.readFileSync(
      path.resolve("src/app/dashboard/finance/page.tsx"),
      "utf8"
    );
    const shell = fs.readFileSync(
      path.resolve("src/components/finance/FinanceWorkspaceShell.tsx"),
      "utf8"
    );

    for (const content of [plPage, jePage]) {
      assert.ok(content.includes("AbortController"));
      assert.ok(content.includes("requestSeqRef"));
      assert.ok(!content.includes("127.0.0.1:8080"));
      assert.ok(!content.includes("localhost:8080"));
      assert.ok(!content.includes("/api/v1/"));
    }

    assert.ok(plPage.includes("/dashboard/finance/journal-entries"));
    assert.ok(plPage.includes("accountCode="));
    assert.ok(jePage.includes("reversalOfEntryId"));
    assert.ok(jePage.includes("reversedByEntryId"));
    assert.ok(jePage.includes("hasPrevious"));
    assert.ok(jePage.includes("hasNext"));
    assert.ok(dashPage.includes("/dashboard/finance/profit-loss"));
    assert.ok(dashPage.includes("/dashboard/finance/journal-entries"));
    assert.ok(shell.includes("Restricted Finance Access"));
    assert.ok(shell.includes("Property Report Unavailable"));
    assert.ok(jePage.includes("Requested page is outside the available range"));
    assert.ok(jePage.includes("Return to First Page"));
    assert.ok(jePage.includes("Go to Last Page"));
    assert.ok(jePage.includes("No Journal Entries Found"));
  });

  it("handles normal, out-of-range, and zero-totalPages pagination display safely", () => {
    const p1 = describeJournalPagination(0, 2, 12);
    assert.equal(p1.status, "ok");
    assert.equal(p1.isOutOfRange, false);
    assert.equal(p1.summaryText, "Showing page 1 of 2 • 12 total matching entries");

    const p2 = describeJournalPagination(1, 2, 12);
    assert.equal(p2.status, "ok");
    assert.equal(p2.summaryText, "Showing page 2 of 2 • 12 total matching entries");

    const oor = describeJournalPagination(99, 2, 12);
    assert.equal(oor.status, "out_of_range");
    assert.equal(oor.isOutOfRange, true);
    assert.equal(oor.lastPageIndex, 1);
    assert.ok(!oor.summaryText.includes("100 of 2"));
    assert.ok(
      oor.summaryText.includes("Requested page is outside the available range")
    );
    assert.ok(oor.summaryText.includes("12 total matching entries"));

    for (const emptyPage of [0, 5]) {
      const zero = describeJournalPagination(emptyPage, 0, 0);
      assert.equal(zero.status, "empty");
      assert.equal(zero.isOutOfRange, false);
      assert.equal(zero.lastPageIndex, 0);
      assert.equal(zero.summaryText, "0 total matching entries");
    }
  });
});
