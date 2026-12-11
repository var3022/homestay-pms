import { describe, it, before, after } from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import { GET as getRefundEvidence } from "../src/app/api/properties/[propertyId]/finance/refund-requests/route.ts";
import { POST as requestRefund } from "../src/app/api/properties/[propertyId]/finance/refund-requests/advance/route.ts";
import { POST as reviewRefund } from "../src/app/api/properties/[propertyId]/finance/refund-requests/[requestId]/review/route.ts";
import { POST as recordVerifiedPayout } from "../src/app/api/properties/[propertyId]/finance/refund-requests/[requestId]/verified-payout/route.ts";
import { GET as listRefundBanks } from "../src/app/api/properties/[propertyId]/finance/refund-bank-accounts/route.ts";

import { encryptSession } from "../src/lib/auth/session.ts";
import { getSessionCookieName } from "../src/lib/auth/cookies.ts";

const PROP = "11111111-1111-4111-8111-111111111111";
const OTHER = "22222222-2222-4222-8222-222222222222";
const url = `http://localhost:3000/api/properties/${PROP}/finance/refund-requests`;

describe("Finance refund evidence proxy remains read-only and property-scoped", () => {
  let mock, lastUrl = "", authHeader = "", status = 200;

  before(async () => {
    process.env.PMS_SESSION_SECRET = "read-only-refund-evidence-unique-session-secret";
    mock = http.createServer((req, res) => {
      lastUrl = req.url ?? "";
      authHeader = req.headers.authorization ?? "";
      res.writeHead(status, { "Content-Type": "application/json" });
      res.end(JSON.stringify(status === 200 ? [] : { message: "Not allowed" }));
    });
    await new Promise(resolve => mock.listen(0, "127.0.0.1", resolve));
    process.env.PMS_API_BASE_URL = `http://127.0.0.1:${mock.address().port}`;
  });

  after(async () => { await new Promise(resolve => mock.close(resolve)); });

  async function cookie() {
    const cipher = await encryptSession({
      accessToken: "refund-audit-session-token",
      accessTokenExpiresAt: Date.now() + 600_000,
      refreshToken: "refund-test-refresh",
      refreshTokenCookieName: getSessionCookieName(),
      staff: { id: "s1", email: "audit@test.local", firstName: "Audit", lastName: "Staff" },
      sessionVersion: 1,
    });
    return `${getSessionCookieName()}=${cipher}`;
  }

  const context = (propertyId = PROP) => ({ params: Promise.resolve({ propertyId }) });

  it("rejects invalid properties and any query override", async () => {
    const ck = await cookie();
    const bad = await getRefundEvidence(new Request(url, { headers: { cookie: ck } }), context("invalid"));
    assert.equal(bad.status, 400);
    assert.ok(bad.headers.get("cache-control")?.includes("no-store"));

    const override = await getRefundEvidence(new Request(url + `?propertyId=${OTHER}`, {
      headers: { cookie: ck },
    }), context());
    assert.equal(override.status, 400);
  });

  it("denies unauthenticated requests and preserves backend forbidden", async () => {
    assert.equal((await getRefundEvidence(new Request(url), context())).status, 401);
    const ck = await cookie();
    status = 403;
    const denied = await getRefundEvidence(new Request(url, { headers: { cookie: ck } }), context());
    assert.equal(denied.status, 403);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/finance/refund-requests`);
    status = 200;
  });

  it("forwards exact scoped read to backend without changing identity", async () => {
    const ck = await cookie();
    const response = await getRefundEvidence(new Request(url, { headers: { cookie: ck } }), context());
    assert.equal(response.status, 200);
    assert.deepEqual(await response.json(), []);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/finance/refund-requests`);
    assert.equal(authHeader, "Bearer refund-audit-session-token");
  });

  it("rejects invalid request or review routing and missing advance idempotency", async () => {
    const ck = await cookie();
    const invalid = await requestRefund(new Request(url + "/advance", {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000" },
      body: "{}",
    }), context());
    assert.equal(invalid.status, 400);

    const bad = await reviewRefund(new Request(url + "/invalid/review", {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000" },
      body: "{}",
    }), { params: Promise.resolve({ propertyId: PROP, requestId: "invalid" }) });
    assert.equal(bad.status, 400);

    const requestId = "33333333-3333-4333-8333-333333333333";
    const override = await reviewRefund(new Request(url + "/" + requestId + "/review?propertyId=" + OTHER, {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000" },
      body: "{}",
    }), { params: Promise.resolve({ propertyId: PROP, requestId }) });
    assert.equal(override.status, 400);
  });

  it("maintains CSRF, session and backend enforcement for advance and review commands", async () => {
    const requestId = "33333333-3333-4333-8333-333333333333";
    const ctxReview = { params: Promise.resolve({ propertyId: PROP, requestId }) };
    const ck = await cookie();
    const unauth = await requestRefund(new Request(url + "/advance", {
      method: "POST", headers: { origin: "http://localhost:3000", "Idempotency-Key": "refund-key-123" },
      body: "{}",
    }), context());
    assert.equal(unauth.status, 401);

    const hostile = await requestRefund(new Request(url + "/advance", {
      method: "POST", headers: { cookie: ck, origin: "https://hostile.example", "Idempotency-Key": "refund-key-123" },
      body: "{}",
    }), context());
    assert.equal(hostile.status, 403);

    status = 403;
    const denied = await reviewRefund(new Request(url + "/" + requestId + "/review", {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000", "Content-Type": "application/json" },
      body: JSON.stringify({ decision: "APPROVED" }),
    }), ctxReview);
    assert.equal(denied.status, 403);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/finance/refund-requests/${requestId}/review`);

    status = 200;
    const posted = await requestRefund(new Request(url + "/advance", {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000",
        "Content-Type": "application/json", "Idempotency-Key": "refund-key-123" },
      body: JSON.stringify({ amount: "200.00", originalAdvanceReceiptId: requestId }),
    }), context());
    assert.equal(posted.status, 200);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/finance/refund-requests/advance`);
    assert.equal(authHeader, "Bearer refund-audit-session-token");
  });

  it("verified payout proxy denies unauthenticated and cross-origin posting and preserves reviewer scope", async () => {
    const requestId = "33333333-3333-4333-8333-333333333333";
    const payoutUrl = url + "/" + requestId + "/verified-payout";
    const ctxReview = { params: Promise.resolve({ propertyId: PROP, requestId }) };
    const noSession = await recordVerifiedPayout(new Request(payoutUrl, {
      method: "POST", headers: { origin: "http://localhost:3000" }, body: "{}",
    }), ctxReview);
    assert.equal(noSession.status, 401);
    const ck = await cookie();
    const invalid = await recordVerifiedPayout(new Request(payoutUrl, {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000" },
      body: "{}",
    }), { params: Promise.resolve({ propertyId: PROP, requestId: "bad-id" }) });
    assert.equal(invalid.status, 400);
    const csrf = await recordVerifiedPayout(new Request(payoutUrl, {
      method: "POST", headers: { cookie: ck, origin: "https://malicious.example" },
      body: "{}",
    }), ctxReview);
    assert.equal(csrf.status, 403);
    status = 403;
    const denied = await recordVerifiedPayout(new Request(payoutUrl, {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000",
        "Content-Type": "application/json" },
      body: JSON.stringify({ bankDebitVerified: true }),
    }), ctxReview);
    assert.equal(denied.status, 403);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/finance/refund-requests/${requestId}/verified-payout`);
    status = 200;
  });

  it("registered bank picker is session protected and property scoped", async () => {
    const banksUrl = `http://localhost:3000/api/properties/${PROP}/finance/refund-bank-accounts`;
    const ck = await cookie();
    const invalid = await listRefundBanks(new Request(banksUrl, { headers: { cookie: ck } }),
      context("invalid"));
    assert.equal(invalid.status, 400);
    const override = await listRefundBanks(new Request(banksUrl + `?propertyId=${OTHER}`, {
      headers: { cookie: ck },
    }), context());
    assert.equal(override.status, 400);
    const anonymous = await listRefundBanks(new Request(banksUrl), context());
    assert.equal(anonymous.status, 401);
    status = 403;
    const restricted = await listRefundBanks(new Request(banksUrl, {
      headers: { cookie: ck },
    }), context());
    assert.equal(restricted.status, 403);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/finance/reconciliation/bank-accounts`);
    status = 200;
  });
});
