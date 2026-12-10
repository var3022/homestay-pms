import { describe, it, before, after } from "node:test";
import assert from "node:assert/strict";
import http from "node:http";

import { GET as getOwners, POST as postOwner } from "../src/app/api/properties/[propertyId]/owners/route.ts";
import { GET as getCapital, POST as postCapital } from "../src/app/api/properties/[propertyId]/owner-capital-contributions/route.ts";
import { GET as getVendors, POST as postVendor } from "../src/app/api/properties/[propertyId]/vendors/route.ts";
import { GET as getExpenses, POST as postExpense } from "../src/app/api/properties/[propertyId]/expenses/route.ts";
import { GET as getPolicies, POST as postPolicy } from "../src/app/api/properties/[propertyId]/asset-policies/route.ts";
import { GET as getAssets, POST as postAsset } from "../src/app/api/properties/[propertyId]/fixed-assets/route.ts";
import { GET as getBillPayments, POST as postBillPayment } from "../src/app/api/properties/[propertyId]/expenses/[expenseId]/payments/route.ts";
import { GET as getBillSummary } from "../src/app/api/properties/[propertyId]/expenses/[expenseId]/payment-summary/route.ts";
import { encryptSession } from "../src/lib/auth/session.ts";
import { getSessionCookieName } from "../src/lib/auth/cookies.ts";

const PROP = "11111111-1111-4111-8111-111111111111";
const OTHER = "22222222-2222-4222-8222-222222222222";
const ROOT = `http://localhost:3000/api/properties/${PROP}`;

describe("Finance manual entry proxy isolation and idempotency", () => {
  let mock;
  let lastUrl = "";
  let lastAuth = "";
  let lastKey = "";
  let lastBody = "";
  let responseStatus = 201;

  before(async () => {
    process.env.PMS_SESSION_SECRET = "manual-entry-test-secret-key-at-least-32-chars";
    mock = http.createServer((req, res) => {
      lastUrl = req.url ?? "";
      lastAuth = req.headers.authorization ?? "";
      lastKey = req.headers["idempotency-key"] ?? "";
      lastBody = "";
      req.on("data", chunk => { lastBody += chunk.toString(); });
      req.on("end", () => {
        res.writeHead(responseStatus, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ id: "posted-record", message: "ok" }));
      });
    });
    await new Promise(resolve => mock.listen(0, "127.0.0.1", resolve));
    process.env.PMS_API_BASE_URL = `http://127.0.0.1:${mock.address().port}`;
  });

  after(async () => {
    await new Promise(resolve => mock.close(resolve));
  });

  async function cookie() {
    const cipher = await encryptSession({
      accessToken: "staff-token", accessTokenExpiresAt: Date.now() + 600_000,
      refreshToken: "refresh-test", refreshTokenCookieName: getSessionCookieName(),
      staff: { id: "s1", email: "finance@test.local", firstName: "F", lastName: "L" },
      sessionVersion: 1,
    });
    return `${getSessionCookieName()}=${cipher}`;
  }

  function context(id = PROP) { return { params: Promise.resolve({ propertyId: id }) }; }

  function request(resource, method, ck, key = "finance-manual-entry-unique-123") {
    return new Request(`${ROOT}/${resource}`, {
      method, headers: {
        origin: "http://localhost:3000", cookie: ck,
        ...(method === "POST" ? { "Content-Type": "application/json", "Idempotency-Key": key } : {}),
      },
      ...(method === "POST" ? { body: JSON.stringify({ amount: "1500.00", currency: "INR" }) } : {}),
    });
  }

  it("rejects invalid property IDs for every finance entry endpoint without contacting backend", async () => {
    const specs = [[getOwners, postOwner], [getCapital, postCapital], [getVendors, postVendor],
      [getExpenses, postExpense], [getPolicies, postPolicy], [getAssets, postAsset]];
    for (const [get, post] of specs) {
      const unauth = await get(new Request(`${ROOT}/owners`), context("not-a-uuid"));
      assert.equal(unauth.status, 400);
      const mut = await post(new Request(`${ROOT}/owners`, { method: "POST", headers: { origin: "http://localhost:3000" } }), context("not-a-uuid"));
      assert.equal(mut.status, 400);
    }
  });

  it("requires staff cookie for GET; fails closed on cross-origin POST", async () => {
    const anon = await getCapital(request("owner-capital-contributions", "GET", ""), context());
    assert.equal(anon.status, 401);
    const ck = await cookie();
    const hostile = new Request(`${ROOT}/expenses`, {
      method: "POST", headers: {
        cookie: ck, origin: "https://foreign.example", "Content-Type": "application/json",
        "Idempotency-Key": "finance-manual-entry-unique-123",
      }, body: JSON.stringify({ amount: "1500.00" }),
    });
    assert.equal((await postExpense(hostile, context())).status, 403);
  });

  it("requires idempotency key for posting capital, expenses, asset policies and assets", async () => {
    const ck = await cookie();
    for (const [route, post] of [
      ["owner-capital-contributions", postCapital], ["expenses", postExpense],
      ["asset-policies", postPolicy], ["fixed-assets", postAsset],
    ]) {
      const response = await post(request(route, "POST", ck, ""), context());
      assert.equal(response.status, 400);
      assert.ok(response.headers.get("cache-control")?.includes("no-store"));
    }
  });

  it("forwards same property, authenticated token, exact body and original idempotency key", async () => {
    const ck = await cookie();
    responseStatus = 201;
    const posted = await postCapital(request("owner-capital-contributions", "POST", ck), context());
    assert.equal(posted.status, 201);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/owner-capital-contributions`);
    assert.equal(lastAuth, "Bearer staff-token");
    assert.equal(lastKey, "finance-manual-entry-unique-123");
    assert.equal(JSON.parse(lastBody).amount, "1500.00");
  });

  it("preserves backend permission rejection without cross-property fallback", async () => {
    const ck = await cookie();
    responseStatus = 403;
    const blocked = await postExpense(request("expenses", "POST", ck), context());
    assert.equal(blocked.status, 403);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/expenses`);
    responseStatus = 201;
  });

  it("validates narrow owner/vendor filters and prevents query overrides on POST", async () => {
    const ck = await cookie();
    const bad = await getCapital(new Request(`${ROOT}/owner-capital-contributions?ownerId=${OTHER}&debug=true`, { headers: { cookie: ck } }), context());
    assert.equal(bad.status, 400);
    const another = await getExpenses(new Request(`${ROOT}/expenses?vendorId=bad-uuid`, { headers: { cookie: ck } }), context());
    assert.equal(another.status, 400);
    const duplicate = await getCapital(new Request(`${ROOT}/owner-capital-contributions?ownerId=${OTHER}&ownerId=${PROP}`, { headers: { cookie: ck } }), context());
    assert.equal(duplicate.status, 400);
    const posting = await postCapital(new Request(`${ROOT}/owner-capital-contributions?otherPropertyId=${OTHER}`, {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000", "Idempotency-Key": "test-valid-123" }, body: "{}",
    }), context());
    assert.equal(posting.status, 400);
  });

  it("asset policy approval and acquisition forward stable idempotency, never another property", async () => {
    const ck = await cookie();
    responseStatus = 201;
    for (const [resource, handler] of [
      ["asset-policies", postPolicy],
      ["fixed-assets", postAsset],
    ]) {
      const req = new Request(`${ROOT}/${resource}`, {
        method: "POST",
        headers: {
          cookie: ck, origin: "http://localhost:3000",
          "Content-Type": "application/json",
          "Idempotency-Key": "asset-intent-unique-987654",
        },
        body: JSON.stringify({ acquisitionCost: "25000.00", evidenceReference: "invoice-fixture" }),
      });
      const resp = await handler(req, context());
      assert.equal(resp.status, 201);
      assert.equal(lastUrl, `/api/v1/properties/${PROP}/${resource}`);
      assert.equal(lastAuth, "Bearer staff-token");
      assert.equal(lastKey, "asset-intent-unique-987654");
      assert.equal(JSON.parse(lastBody).evidenceReference, "invoice-fixture");
    }
  });

  it("backend denies asset policy approval and creation without bypass or fallback", async () => {
    const ck = await cookie();
    responseStatus = 403;
    for (const [resource, handler] of [
      ["asset-policies", postPolicy],
      ["fixed-assets", postAsset],
    ]) {
      const response = await handler(request(resource, "POST", ck), context());
      assert.equal(response.status, 403);
      assert.equal(lastUrl, `/api/v1/properties/${PROP}/${resource}`);
    }
    responseStatus = 201;
  });

  it("GET endpoints always scope requests to the explicit property", async () => {
    const ck = await cookie();
    responseStatus = 200;
    for (const [resource, handler] of [
      ["owners", getOwners], ["vendors", getVendors], ["asset-policies", getPolicies],
      ["fixed-assets", getAssets],
    ]) {
      const response = await handler(request(resource, "GET", ck), context());
      assert.equal(response.status, 200);
      assert.equal(lastUrl, `/api/v1/properties/${PROP}/${resource}`);
    }
  });

  it("supplier payment routes reject invalid expense IDs, query overrides and missing keys", async () => {
    const ck = await cookie();
    const expenseId = "33333333-3333-4333-8333-333333333333";
    const contextBill = (id = expenseId, prop = PROP) => ({
      params: Promise.resolve({ propertyId: prop, expenseId: id }),
    });
    const base = `${ROOT}/expenses/${expenseId}`;
    assert.equal((await getBillSummary(new Request(base + "/payment-summary", { headers: { cookie: ck } }), contextBill("not-a-uuid"))).status, 400);
    assert.equal((await getBillPayments(new Request(base + "/payments", { headers: { cookie: ck } }), contextBill(expenseId, "not-a-uuid"))).status, 400);
    assert.equal((await getBillSummary(new Request(base + "/payment-summary?propertyId=" + OTHER, { headers: { cookie: ck } }), contextBill())).status, 400);
    assert.equal((await postBillPayment(new Request(base + "/payments", {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000" }, body: "{}",
    }), contextBill())).status, 400);
    assert.equal((await postBillPayment(new Request(base + "/payments?expenseId=" + OTHER, {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000", "Idempotency-Key": "supplier-key-12345678" }, body: "{}",
    }), contextBill())).status, 400);
  });

  it("supplier payments require staff session and same-origin posting; preserve backend denials", async () => {
    const ck = await cookie();
    const expenseId = "33333333-3333-4333-8333-333333333333";
    const contextBill = { params: Promise.resolve({ propertyId: PROP, expenseId }) };
    const url = `${ROOT}/expenses/${expenseId}/payments`;
    assert.equal((await getBillPayments(new Request(url), contextBill)).status, 401);
    assert.equal((await postBillPayment(new Request(url, {
      method: "POST", headers: { cookie: ck, origin: "https://hostile.example", "Idempotency-Key": "supplier-key-12345678" }, body: "{}",
    }), contextBill)).status, 403);
    responseStatus = 403;
    const denied = await postBillPayment(new Request(url, {
      method: "POST", headers: { cookie: ck, origin: "http://localhost:3000",
        "Content-Type": "application/json", "Idempotency-Key": "supplier-key-12345678" },
      body: JSON.stringify({ paymentMethod: "BANK_PAYMENT", amount: "100.00" }),
    }), contextBill);
    assert.equal(denied.status, 403);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/expenses/${expenseId}/payments`);
    assert.equal(lastKey, "supplier-key-12345678");
    assert.equal(lastAuth, "Bearer staff-token");
    responseStatus = 201;
  });

  it("supplier bill GET summary and verified payment route stay scoped to the selected bill", async () => {
    const ck = await cookie();
    const expenseId = "33333333-3333-4333-8333-333333333333";
    const contextBill = { params: Promise.resolve({ propertyId: PROP, expenseId }) };
    responseStatus = 200;
    const summary = await getBillSummary(new Request(`${ROOT}/expenses/${expenseId}/payment-summary`, { headers: { cookie: ck } }), contextBill);
    assert.equal(summary.status, 200);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/expenses/${expenseId}/payment-summary`);
    responseStatus = 201;
    const body = { paymentMethod: "BANK_PAYMENT", amount: "100.00", currency: "INR", bankDebitVerified: true };
    const payment = await postBillPayment(new Request(`${ROOT}/expenses/${expenseId}/payments`, {
      method: "POST",
      headers: { cookie: ck, origin: "http://localhost:3000",
        "Content-Type": "application/json", "Idempotency-Key": "supplier-key-12345678" },
      body: JSON.stringify(body),
    }), contextBill);
    assert.equal(payment.status, 201);
    assert.equal(lastUrl, `/api/v1/properties/${PROP}/expenses/${expenseId}/payments`);
    assert.equal(lastKey, "supplier-key-12345678");
    assert.deepEqual(JSON.parse(lastBody), body);
  });
});
