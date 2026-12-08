import { describe, it, before, after } from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import fs from "node:fs";
import path from "node:path";

import { GET as cashbookProxy } from "../src/app/api/properties/[propertyId]/finance/cashbook/route.ts";
import { GET as bankbookProxy } from "../src/app/api/properties/[propertyId]/finance/bankbook/route.ts";
import { encryptSession } from "../src/lib/auth/session.ts";
import { getSessionCookieName } from "../src/lib/auth/cookies.ts";
import {
  DEFAULT_ACCOUNT_BOOK_PAGE_SIZE,
  describeAccountBookPagination,
  formatInrExact,
} from "../src/lib/finance/reporting.ts";

const PROP_A = "11111111-1111-4111-8111-111111111111";
const PROP_B = "22222222-2222-4222-8222-222222222222";

describe("Cashbook and Bankbook Frontend V1 & Proxy Test Suite", () => {
  let mockBackend;
  let lastRequestUrl = "";
  let lastAuthHeader = "";
  let mockStatus = 200;
  let mockBody = {};

  before(async () => {
    process.env.PMS_SESSION_SECRET =
      "test-finance-21e-session-secret-at-least-32-chars!";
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
      accessToken: "jwt-book-21e-token",
      accessTokenExpiresAt: Date.now() + 900_000,
      refreshToken: "ref-book-21e",
      refreshTokenCookieName: getSessionCookieName(),
      staff: {
        id: "staff-acc-21e",
        email: "acc21e@lavivante.test",
        firstName: "Asha",
        lastName: "Accountant",
      },
      sessionVersion: 1,
    });
    return `${getSessionCookieName()}=${cipher}`;
  }

  it("rejects invalid UUID, missing/invalid/inverted dates, page/size bounds, duplicate params, and accountId override", async () => {
    const cookie = await makeSessionCookie();

    for (const [fn, endpoint] of [
      [cashbookProxy, "cashbook"],
      [bankbookProxy, "bankbook"],
    ]) {
      const badUuid = new Request(
        `http://localhost:3000/api/properties/not-a-uuid/finance/${endpoint}?from=2026-12-01&to=2026-12-07`,
        { headers: { cookie } }
      );
      const badUuidRes = await fn(badUuid, {
        params: Promise.resolve({ propertyId: "not-a-uuid" }),
      });
      assert.equal(badUuidRes.status, 400);
      assert.ok(badUuidRes.headers.get("Cache-Control")?.includes("no-store"));

      const badQueries = [
        "from=2026-12-01",
        "from=2026-02-30&to=2026-03-01",
        "from=2026-12-10&to=2026-12-01",
        "from=2020-01-01&to=2026-12-01",
        "from=2026-12-01&to=2026-12-07&page=-1&size=50",
        "from=2026-12-01&to=2026-12-07&page=0&size=0",
        "from=2026-12-01&to=2026-12-07&page=0&size=101",
        "from=2026-12-01&from=2026-12-05&to=2026-12-07",
        "from=2026-12-01&to=2026-12-07&to=2026-12-08",
        "from=2026-12-01&to=2026-12-07&page=0&page=1",
        "from=2026-12-01&to=2026-12-07&size=25&size=50",
        "from=2026-12-01&to=2026-12-07&accountId=1010",
        "from=2026-12-01&to=2026-12-07&unexpected=dropme",
      ];
      for (const q of badQueries) {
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

  it("forwards scoped Cashbook and Bankbook queries with Bearer token and preserves 401/403/404/500", async () => {
    const unauthReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/cashbook?from=2026-12-01&to=2026-12-07`
    );
    const unauthRes = await cashbookProxy(unauthReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(unauthRes.status, 401);

    const cookie = await makeSessionCookie();
    mockStatus = 200;
    mockBody = { ok: true };

    const cashReq = new Request(
      `http://localhost:3000/api/properties/${PROP_A}/finance/cashbook?from=2026-12-01&to=2026-12-07&page=1&size=25`,
      { headers: { cookie } }
    );
    const cashRes = await cashbookProxy(cashReq, {
      params: Promise.resolve({ propertyId: PROP_A }),
    });
    assert.equal(cashRes.status, 200);
    assert.equal(lastAuthHeader, "Bearer jwt-book-21e-token");
    assert.equal(
      lastRequestUrl,
      `/api/v1/properties/${PROP_A}/finance/cashbook?from=2026-12-01&to=2026-12-07&page=1&size=25`
    );

    const bankReq = new Request(
      `http://localhost:3000/api/properties/${PROP_B}/finance/bankbook?from=2026-12-01&to=2026-12-07&page=0&size=50`,
      { headers: { cookie } }
    );
    const bankRes = await bankbookProxy(bankReq, {
      params: Promise.resolve({ propertyId: PROP_B }),
    });
    assert.equal(bankRes.status, 200);
    assert.equal(
      lastRequestUrl,
      `/api/v1/properties/${PROP_B}/finance/bankbook?from=2026-12-01&to=2026-12-07&page=0&size=50`
    );

    for (const statusCode of [403, 404, 500]) {
      mockStatus = statusCode;
      mockBody = { message: `Simulated ${statusCode}` };
      const errReq = new Request(
        `http://localhost:3000/api/properties/${PROP_A}/finance/bankbook?from=2026-12-01&to=2026-12-07`,
        { headers: { cookie } }
      );
      const errRes = await bankbookProxy(errReq, {
        params: Promise.resolve({ propertyId: PROP_A }),
      });
      assert.equal(errRes.status, statusCode);
      assert.ok(errRes.headers.get("Cache-Control")?.includes("no-store"));
    }
    mockStatus = 200;
  });

  it("formats negative and large balances accurately and describes normal, empty, and out-of-range movement pagination", () => {
    assert.equal(DEFAULT_ACCOUNT_BOOK_PAGE_SIZE, 50);
    assert.equal(formatInrExact("-250.00"), "-₹250.00");
    assert.equal(formatInrExact("999999765.43"), "₹99,99,99,765.43");
    assert.equal(formatInrExact(null), "Unavailable");

    const ok = describeAccountBookPagination(0, 3, 5);
    assert.equal(ok.status, "ok");
    assert.equal(ok.summaryText, "Showing page 1 of 3 • 5 total matching movements");

    const oor = describeAccountBookPagination(99, 3, 5);
    assert.equal(oor.status, "out_of_range");
    assert.equal(oor.isOutOfRange, true);
    assert.equal(oor.lastPageIndex, 2);
    assert.ok(!oor.summaryText.includes("100 of 3"));

    const empty = describeAccountBookPagination(0, 0, 0);
    assert.equal(empty.status, "empty");
    assert.equal(empty.summaryText, "0 total matching movements");
  });

  it("enforces Cashbook/Bankbook UI disclaimers, stale-response guards, Journal drill-down links, and navigation", () => {
    const view = fs.readFileSync(
      path.resolve("src/components/finance/FinanceAccountBookView.tsx"),
      "utf8"
    );
    const cashPage = fs.readFileSync(
      path.resolve("src/app/dashboard/finance/cashbook/page.tsx"),
      "utf8"
    );
    const bankPage = fs.readFileSync(
      path.resolve("src/app/dashboard/finance/bankbook/page.tsx"),
      "utf8"
    );
    const shell = fs.readFileSync(
      path.resolve("src/components/finance/FinanceWorkspaceShell.tsx"),
      "utf8"
    );
    const dash = fs.readFileSync(
      path.resolve("src/app/dashboard/finance/page.tsx"),
      "utf8"
    );

    assert.ok(cashPage.includes('bookKind="cashbook"'));
    assert.ok(bankPage.includes('bookKind="bankbook"'));
    assert.ok(view.includes("AbortController"));
    assert.ok(view.includes("requestSeqRef"));
    assert.ok(!view.includes("127.0.0.1:8080"));
    assert.ok(!view.includes("/api/v1/"));
    const normalizedView = view.replace(/\s+/g, " ");
    assert.ok(normalizedView.includes("not a confirmed physical cash count"));
    assert.ok(normalizedView.includes("not been reconciled against an external bank statement"));
    assert.ok(view.includes("/dashboard/finance/journal-entries"));
    assert.ok(view.includes("accountCode="));
    assert.ok(view.includes("Return to First Page"));
    assert.ok(view.includes("No Account Movements Found"));
    assert.ok(shell.includes("/dashboard/finance/cashbook"));
    assert.ok(shell.includes("/dashboard/finance/bankbook"));
    assert.ok(dash.includes("/dashboard/finance/cashbook"));
    assert.ok(dash.includes("/dashboard/finance/bankbook"));
  });
});
