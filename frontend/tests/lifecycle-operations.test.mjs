import { describe, it, before, after } from "node:test";
import assert from "node:assert/strict";
import http from "node:http";
import fs from "node:fs";
import path from "node:path";

process.env.PMS_SESSION_SECRET =
  "test-secret-at-least-32-characters-for-aes-256-gcm!";

import { encryptSession } from "../src/lib/auth/session.ts";
import { DEV_COOKIE_NAME } from "../src/lib/auth/cookies.ts";
import { PATCH as cancelReservationRoute } from "../src/app/api/reservations/[id]/cancel/route.ts";
import { PATCH as releaseAssignmentRoute } from "../src/app/api/room-assignments/[id]/release/route.ts";
import { POST as reassignAssignmentRoute } from "../src/app/api/room-assignments/[id]/reassign/route.ts";
import { PATCH as roomStatusRoute } from "../src/app/api/rooms/[id]/status/route.ts";
import {
  canCancelReservation,
  canReassignRoomAssignment,
  hasPostedFolioTransactions,
  evaluateRoomAssignmentReleaseEligibility,
  getEligibleReplacementRooms,
} from "../src/lib/reservations/lifecycle.ts";
import {
  getAllowedOperationalStatusTransitions,
  isRoomReadyForCheckIn,
} from "../src/lib/rooms/housekeeping.ts";
import { ApiRequestError, isUncertainError } from "../src/lib/mutation-error.ts";

describe("PMS Reservation Cancellation, Assignment Release & Room Status Operations Suite", () => {
  let mockServer;
  let mockPort;

  const RESERVATION_UUID = "11111111-1111-4111-8111-111111111111";
  const OTA_RESERVATION_UUID = "22222222-2222-4222-8222-222222222222";
  const CHECKED_IN_UUID = "33333333-3333-4333-8333-333333333333";
  const ASSIGNMENT_UUID = "44444444-4444-4444-8444-444444444444";
  const RELEASED_ASSIGNMENT_UUID = "55555555-5555-4555-8555-555555555555";
  const BLOCKED_ASSIGNMENT_UUID = "66666666-6666-4666-8666-666666666666";
  const ROOM_UUID = "77777777-7777-4777-8777-777777777777";
  const FORBIDDEN_UUID = "88888888-8888-4888-8888-888888888888";
  const CONFLICT_UUID = "99999999-9999-4999-8999-999999999999";

  const validStaff = {
    id: "staff-uuid-1",
    email: "frontdesk@homestay.local",
    firstName: "Asha",
    lastName: "Staff",
  };

  async function buildSessionCookie(accessToken = "valid-jwt-token") {
    const token = await encryptSession({
      staff: validStaff,
      accessToken,
      refreshToken: "valid-refresh-token",
      refreshTokenCookieName: "pms-refresh-dev",
      accessTokenExpiresAt: Date.now() + 900_000,
      sessionVersion: 1,
    });
    return `${DEV_COOKIE_NAME}=${token}`;
  }

  before(async () => {
    mockServer = http.createServer(async (req, res) => {
      const url = new URL(req.url, `http://${req.headers.host}`);
      const chunks = [];
      for await (const chunk of req) chunks.push(chunk);
      const rawBody = Buffer.concat(chunks).toString("utf8");

      if (url.pathname === `/api/v1/reservations/${RESERVATION_UUID}/cancel` && req.method === "PATCH") {
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            id: RESERVATION_UUID,
            status: "CANCELLED",
            bookingSourceId: "src-direct",
          })
        );
        return;
      }

      if (url.pathname === `/api/v1/reservations/${OTA_RESERVATION_UUID}/cancel` && req.method === "PATCH") {
        res.writeHead(400, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            message:
              "OTA bookings cannot be cancelled locally. Cancellation must be confirmed by the booking platform.",
          })
        );
        return;
      }

      if (url.pathname === `/api/v1/reservations/${CHECKED_IN_UUID}/cancel` && req.method === "PATCH") {
        res.writeHead(400, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            message: "Reservation cannot be cancelled from status: CHECKED_IN",
          })
        );
        return;
      }

      if (url.pathname === `/api/v1/reservations/${FORBIDDEN_UUID}/cancel` && req.method === "PATCH") {
        res.writeHead(403, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ message: "Forbidden: insufficient staff permission." }));
        return;
      }

      if (url.pathname === `/api/v1/reservations/${CONFLICT_UUID}/cancel` && req.method === "PATCH") {
        res.writeHead(409, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ message: "Concurrent reservation state conflict." }));
        return;
      }

      if (url.pathname === `/api/v1/room-assignments/${ASSIGNMENT_UUID}/release` && req.method === "PATCH") {
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            id: ASSIGNMENT_UUID,
            status: "RELEASED",
          })
        );
        return;
      }

      if (url.pathname === `/api/v1/room-assignments/${RELEASED_ASSIGNMENT_UUID}/release` && req.method === "PATCH") {
        res.writeHead(400, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ message: "Room assignment is already released" }));
        return;
      }

      if (url.pathname === `/api/v1/room-assignments/${BLOCKED_ASSIGNMENT_UUID}/release` && req.method === "PATCH") {
        res.writeHead(400, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            message:
              "Cannot release room assignment because it would leave insufficient room coverage for date 2026-12-10. Assign a replacement room before releasing this assignment.",
          })
        );
        return;
      }

      if (url.pathname === `/api/v1/rooms/${ROOM_UUID}/status` && req.method === "PATCH") {
        const parsed = rawBody ? JSON.parse(rawBody) : {};
        res.writeHead(200, { "Content-Type": "application/json" });
        res.end(
          JSON.stringify({
            id: ROOM_UUID,
            roomNumber: "101",
            status: parsed.status,
            housekeepingStatus: "DIRTY",
            active: true,
          })
        );
        return;
      }

      if (url.pathname === `/api/v1/room-assignments/${ASSIGNMENT_UUID}/reassign` && req.method === "POST") {
        const parsed = rawBody ? JSON.parse(rawBody) : {};
        const idemKey = req.headers["idempotency-key"];
        if (parsed.newRoomId === CONFLICT_UUID) {
          res.writeHead(409, { "Content-Type": "application/json" });
          res.end(JSON.stringify({ message: "Concurrent room assignment conflict." }));
          return;
        }
        if (parsed.newRoomId === FORBIDDEN_UUID) {
          res.writeHead(403, { "Content-Type": "application/json" });
          res.end(JSON.stringify({ message: "Forbidden: insufficient staff permission." }));
          return;
        }
        res.writeHead(201, {
          "Content-Type": "application/json",
          "Idempotency-Key": String(idemKey || ""),
        });
        res.end(
          JSON.stringify({
            id: "aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa",
            reservationRoomId: "rr-1",
            roomId: parsed.newRoomId,
            assignedFrom: "2026-12-10",
            assignedUntil: "2026-12-12",
            status: "ASSIGNED",
          })
        );
        return;
      }

      res.writeHead(404, { "Content-Type": "application/json" });
      res.end(JSON.stringify({ message: "Not found" }));
    });

    await new Promise((resolve) => {
      mockServer.listen(0, "127.0.0.1", () => {
        mockPort = mockServer.address().port;
        process.env.PMS_API_BASE_URL = `http://127.0.0.1:${mockPort}`;
        process.env.PMS_FRONTEND_ORIGIN = "http://localhost:3000";
        resolve();
      });
    });
  });

  after(async () => {
    await new Promise((resolve) => mockServer.close(resolve));
  });

  it("A & B: cancels DIRECT PENDING and CONFIRMED reservations via proxy and UI eligibility", async () => {
    const directSource = { id: "src-1", code: "DIRECT", name: "Direct" };
    assert.equal(
      canCancelReservation(
        { id: RESERVATION_UUID, status: "PENDING", checkInDate: "2026-12-10", checkOutDate: "2026-12-12" },
        directSource
      ),
      true
    );
    assert.equal(
      canCancelReservation(
        { id: RESERVATION_UUID, status: "CONFIRMED", checkInDate: "2026-12-10", checkOutDate: "2026-12-12" },
        directSource
      ),
      true
    );

    const cookie = await buildSessionCookie();
    const req = new Request(`http://localhost:3000/api/reservations/${RESERVATION_UUID}/cancel`, {
      method: "PATCH",
      headers: {
        Origin: "http://localhost:3000",
        Cookie: cookie,
      },
    });
    const res = await cancelReservationRoute(req, {
      params: Promise.resolve({ id: RESERVATION_UUID }),
    });
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.equal(body.status, "CANCELLED");
    assert.ok(res.headers.get("Cache-Control")?.includes("no-store"));
  });

  it("C: rejects OTA cancellation in UI eligibility and forwards backend OTA rejection", async () => {
    for (const code of ["BOOKING_COM", "AIRBNB", "AGODA", "MMT"]) {
      assert.equal(
        canCancelReservation(
          { id: OTA_RESERVATION_UUID, status: "CONFIRMED", checkInDate: "2026-12-10", checkOutDate: "2026-12-12" },
          { id: `src-${code}`, code }
        ),
        false
      );
    }

    const cookie = await buildSessionCookie();
    const req = new Request(`http://localhost:3000/api/reservations/${OTA_RESERVATION_UUID}/cancel`, {
      method: "PATCH",
      headers: { Origin: "http://localhost:3000", Cookie: cookie },
    });
    const res = await cancelReservationRoute(req, {
      params: Promise.resolve({ id: OTA_RESERVATION_UUID }),
    });
    assert.equal(res.status, 400);
    const body = await res.json();
    assert.match(body.message, /OTA bookings cannot be cancelled locally/i);
  });

  it("D: rejects CHECKED_IN and terminal reservation cancellation in UI and backend", async () => {
    const directSource = { id: "src-1", code: "DIRECT" };
    for (const status of ["CHECKED_IN", "CHECKED_OUT", "CANCELLED", "NO_SHOW"]) {
      assert.equal(
        canCancelReservation(
          { id: CHECKED_IN_UUID, status, checkInDate: "2026-12-10", checkOutDate: "2026-12-12" },
          directSource
        ),
        false
      );
    }

    const cookie = await buildSessionCookie();
    const req = new Request(`http://localhost:3000/api/reservations/${CHECKED_IN_UUID}/cancel`, {
      method: "PATCH",
      headers: { Origin: "http://localhost:3000", Cookie: cookie },
    });
    const res = await cancelReservationRoute(req, {
      params: Promise.resolve({ id: CHECKED_IN_UUID }),
    });
    assert.equal(res.status, 400);
    const body = await res.json();
    assert.match(body.message, /CHECKED_IN/);
  });

  it("E & F: detects posted folio transactions for cancellation financial warning", () => {
    assert.equal(hasPostedFolioTransactions(null, false), false);
    assert.equal(hasPostedFolioTransactions(null, true), true);
    assert.equal(
      hasPostedFolioTransactions(
        {
          folioId: "f-1",
          folioNumber: "FOL-1",
          propertyId: "p-1",
          reservationId: RESERVATION_UUID,
          guestId: "g-1",
          currency: "INR",
          estimatedAccommodationCharges: "3000.00",
          draftIncidentals: "0.00",
          postedEarnedCharges: "0.00",
          advanceReceiptsTotal: "1000.00",
          depositApplicationsTotal: "0.00",
          directArCollectionsTotal: "0.00",
          actualOutstandingReceivable: "0.00",
          unappliedDepositLiability: "1000.00",
          hypotheticalSettlementRemaining: "2000.00",
          folioSubledgerReconciled: true,
          propertyLedgerReconciled: true,
          generatedAt: null,
        },
        true
      ),
      true
    );

    const reservationsSource = fs.readFileSync(
      path.join(process.cwd(), "src/app/dashboard/reservations/page.tsx"),
      "utf8"
    );
    assert.match(reservationsSource, /Cancellation does not automatically refund guest payments/i);
    assert.match(reservationsSource, /Financial Warning: Posted Folio \/ Accounting Records Present/i);
  });

  it("G: handles 401 unauthenticated, 403 forbidden, and 409 uncertain cancellation responses", async () => {
    const unauthReq = new Request(`http://localhost:3000/api/reservations/${RESERVATION_UUID}/cancel`, {
      method: "PATCH",
      headers: { Origin: "http://localhost:3000" },
    });
    const unauthRes = await cancelReservationRoute(unauthReq, {
      params: Promise.resolve({ id: RESERVATION_UUID }),
    });
    assert.equal(unauthRes.status, 401);

    const cookie = await buildSessionCookie();
    const forbiddenReq = new Request(`http://localhost:3000/api/reservations/${FORBIDDEN_UUID}/cancel`, {
      method: "PATCH",
      headers: { Origin: "http://localhost:3000", Cookie: cookie },
    });
    const forbiddenRes = await cancelReservationRoute(forbiddenReq, {
      params: Promise.resolve({ id: FORBIDDEN_UUID }),
    });
    assert.equal(forbiddenRes.status, 403);

    const conflictReq = new Request(`http://localhost:3000/api/reservations/${CONFLICT_UUID}/cancel`, {
      method: "PATCH",
      headers: { Origin: "http://localhost:3000", Cookie: cookie },
    });
    const conflictRes = await cancelReservationRoute(conflictReq, {
      params: Promise.resolve({ id: CONFLICT_UUID }),
    });
    assert.equal(conflictRes.status, 409);
    assert.equal(isUncertainError(new ApiRequestError("Concurrent reservation state conflict.", 409)), true);
  });

  it("H, I, J & K: assignment release eligibility, RELEASED block, coverage guard, and proxy forwarding", async () => {
    const reservation = {
      id: RESERVATION_UUID,
      status: "CONFIRMED",
      checkInDate: "2026-12-10",
      checkOutDate: "2026-12-12",
    };
    const resRoom = { id: "rr-1", quantity: 1, cancelledQuantity: 0 };
    const extraResRoom = { id: "rr-2", quantity: 1, cancelledQuantity: 0 };

    // Eligible when extra assignment covers the dates
    const a1 = {
      id: ASSIGNMENT_UUID,
      reservationRoomId: "rr-2",
      roomId: ROOM_UUID,
      assignedFrom: "2026-12-10",
      assignedUntil: "2026-12-12",
      status: "ASSIGNED",
    };
    const a2 = {
      id: "44444444-4444-4444-8444-444444444445",
      reservationRoomId: "rr-2",
      roomId: "77777777-7777-4777-8777-777777777778",
      assignedFrom: "2026-12-10",
      assignedUntil: "2026-12-12",
      status: "ASSIGNED",
    };
    assert.equal(
      evaluateRoomAssignmentReleaseEligibility(a1, reservation, { id: ROOM_UUID, status: "AVAILABLE" }, extraResRoom, [a1, a2]).allowed,
      true
    );

    // Already RELEASED blocked
    assert.equal(
      evaluateRoomAssignmentReleaseEligibility(
        { ...a1, id: RELEASED_ASSIGNMENT_UUID, status: "RELEASED" },
        reservation
      ).allowed,
      false
    );

    // CHECKED_IN or OCCUPIED blocked
    assert.equal(
      evaluateRoomAssignmentReleaseEligibility(a1, { ...reservation, status: "CHECKED_IN" }).allowed,
      false
    );
    assert.equal(
      evaluateRoomAssignmentReleaseEligibility(a1, reservation, { id: ROOM_UUID, status: "OCCUPIED" }).allowed,
      false
    );

    // Coverage insufficient blocked (fully assigned single-room reservation)
    const soloAssignment = { ...a1, id: BLOCKED_ASSIGNMENT_UUID, reservationRoomId: "rr-1" };
    const coverageCheck = evaluateRoomAssignmentReleaseEligibility(
      soloAssignment,
      reservation,
      { id: ROOM_UUID, status: "AVAILABLE" },
      resRoom,
      [soloAssignment]
    );
    assert.equal(coverageCheck.allowed, false);
    assert.match(coverageCheck.reason, /insufficient room coverage/i);

    // Partial-date assignment coverage: another assignment covers 2026-12-10..12,
    // leaving 2026-12-12 uncovered for a 3-night assignment 2026-12-10..13 -> blocked on 2026-12-12
    const threeNightRes = { ...reservation, checkOutDate: "2026-12-13" };
    const fullThreeNight = { ...a1, assignedUntil: "2026-12-13" };
    const partialTwoNight = { ...a2, assignedUntil: "2026-12-12" };
    const partialCoverageCheck = evaluateRoomAssignmentReleaseEligibility(
      fullThreeNight,
      threeNightRes,
      { id: ROOM_UUID, status: "AVAILABLE" },
      extraResRoom,
      [fullThreeNight, partialTwoNight]
    );
    assert.equal(partialCoverageCheck.allowed, false);
    assert.match(partialCoverageCheck.reason, /2026-12-12/);

    // Eligible when cancelledQuantity reduces requiredQuantity to 0
    const cancelledUnitRoom = { id: "rr-3", quantity: 1, cancelledQuantity: 1 };
    assert.equal(
      evaluateRoomAssignmentReleaseEligibility(
        { ...a1, reservationRoomId: "rr-3" },
        reservation,
        { id: ROOM_UUID, status: "AVAILABLE" },
        cancelledUnitRoom,
        [{ ...a1, reservationRoomId: "rr-3" }]
      ).allowed,
      true
    );

    // Verify production UI hides Release button when !releaseEligibility.allowed and shows dedicated workflow message
    const reservationsSource = fs.readFileSync(
      path.join(process.cwd(), "src/app/dashboard/reservations/page.tsx"),
      "utf8"
    );
    assert.match(reservationsSource, /releaseEligibility\.allowed &&/);
    assert.match(
      reservationsSource,
      /Changing this assigned room requires a dedicated room-reassignment workflow\./
    );
    assert.match(
      reservationsSource,
      /folioSnapshot\?\.reservationId === selectedReservation\.id/
    );

    const cookie = await buildSessionCookie();
    const okRes = await releaseAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/${ASSIGNMENT_UUID}/release`, {
        method: "PATCH",
        headers: { Origin: "http://localhost:3000", Cookie: cookie },
      }),
      { params: Promise.resolve({ id: ASSIGNMENT_UUID }) }
    );
    assert.equal(okRes.status, 200);
    assert.equal((await okRes.json()).status, "RELEASED");

    const blockedRes = await releaseAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/${BLOCKED_ASSIGNMENT_UUID}/release`, {
        method: "PATCH",
        headers: { Origin: "http://localhost:3000", Cookie: cookie },
      }),
      { params: Promise.resolve({ id: BLOCKED_ASSIGNMENT_UUID }) }
    );
    assert.equal(blockedRes.status, 400);
    assert.match((await blockedRes.json()).message, /insufficient room coverage/i);
  });

  it("L, M, N & O: room OUT_OF_SERVICE, restore AVAILABLE, never OCCUPIED, and housekeeping readiness separate", async () => {
    assert.deepEqual(getAllowedOperationalStatusTransitions({ status: "AVAILABLE" }), ["OUT_OF_SERVICE"]);
    assert.deepEqual(getAllowedOperationalStatusTransitions({ status: "OUT_OF_SERVICE" }), ["AVAILABLE"]);
    assert.deepEqual(getAllowedOperationalStatusTransitions({ status: "OCCUPIED" }), []);

    // Restoring AVAILABLE while DIRTY is still NOT ready for check-in
    assert.equal(
      isRoomReadyForCheckIn({
        id: ROOM_UUID,
        propertyId: "p-1",
        roomTypeId: "rt-1",
        roomNumber: "101",
        baseOccupancy: 2,
        maxOccupancy: 3,
        status: "AVAILABLE",
        housekeepingStatus: "DIRTY",
        active: true,
      }),
      false
    );

    const cookie = await buildSessionCookie();
    const outRes = await roomStatusRoute(
      new Request(`http://localhost:3000/api/rooms/${ROOM_UUID}/status`, {
        method: "PATCH",
        headers: {
          "Content-Type": "application/json",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ status: "OUT_OF_SERVICE" }),
      }),
      { params: Promise.resolve({ id: ROOM_UUID }) }
    );
    assert.equal(outRes.status, 200);
    assert.equal((await outRes.json()).status, "OUT_OF_SERVICE");

    const availRes = await roomStatusRoute(
      new Request(`http://localhost:3000/api/rooms/${ROOM_UUID}/status`, {
        method: "PATCH",
        headers: {
          "Content-Type": "application/json",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ status: "AVAILABLE" }),
      }),
      { params: Promise.resolve({ id: ROOM_UUID }) }
    );
    assert.equal(availRes.status, 200);
    assert.equal((await availRes.json()).status, "AVAILABLE");

    // Reject manual OCCUPIED transition in proxy
    const occupiedRes = await roomStatusRoute(
      new Request(`http://localhost:3000/api/rooms/${ROOM_UUID}/status`, {
        method: "PATCH",
        headers: {
          "Content-Type": "application/json",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ status: "OCCUPIED" }),
      }),
      { params: Promise.resolve({ id: ROOM_UUID }) }
    );
    assert.equal(occupiedRes.status, 400);
  });

  it("P, Q & R: enforces UUID validation, CSRF Origin protection, and no-store headers across all 3 new proxies", async () => {
    const cookie = await buildSessionCookie();

    for (const [fn, url, body] of [
      [cancelReservationRoute, "http://localhost:3000/api/reservations/not-a-uuid/cancel", undefined],
      [releaseAssignmentRoute, "http://localhost:3000/api/room-assignments/not-a-uuid/release", undefined],
      [roomStatusRoute, "http://localhost:3000/api/rooms/not-a-uuid/status", JSON.stringify({ status: "OUT_OF_SERVICE" })],
    ]) {
      const badUuidRes = await fn(
        new Request(url, {
          method: "PATCH",
          headers: { "Content-Type": "application/json", Origin: "http://localhost:3000", Cookie: cookie },
          body,
        }),
        { params: Promise.resolve({ id: "not-a-uuid" }) }
      );
      assert.equal(badUuidRes.status, 400);
      assert.ok(badUuidRes.headers.get("Cache-Control")?.includes("no-store"));
    }

    const csrfRes = await cancelReservationRoute(
      new Request(`http://localhost:3000/api/reservations/${RESERVATION_UUID}/cancel`, {
        method: "PATCH",
        headers: { Origin: "https://evil.example", Cookie: cookie },
      }),
      { params: Promise.resolve({ id: RESERVATION_UUID }) }
    );
    assert.equal(csrfRes.status, 403);
  });

  it("S & T: removes dead /dashboard/guests and /dashboard/settings links and preserves billing/reservation UI", () => {
    const dashboardSource = fs.readFileSync(
      path.join(process.cwd(), "src/app/dashboard/page.tsx"),
      "utf8"
    );
    assert.doesNotMatch(dashboardSource, /href=["']\/dashboard\/guests["']/);
    assert.doesNotMatch(dashboardSource, /href=["']\/dashboard\/settings["']/);
    assert.match(dashboardSource, /Coming soon/);

    const reservationsSource = fs.readFileSync(
      path.join(process.cwd(), "src/app/dashboard/reservations/page.tsx"),
      "utf8"
    );
    assert.match(reservationsSource, /<ReservationBillingPanel/);
    assert.match(reservationsSource, /Confirm reservation/);
    assert.match(reservationsSource, /Check in guest/);
    assert.match(reservationsSource, /Confirm checkout/);
  });

  it("U & V: atomic room reassignment proxy, Idempotency-Key, Change Room eligibility, candidate filtering, and UI safety", async () => {
    const cookie = await buildSessionCookie();

    // Missing Idempotency-Key rejected 400
    const missingKeyRes = await reassignAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/${ASSIGNMENT_UUID}/reassign`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ newRoomId: ROOM_UUID }),
      }),
      { params: Promise.resolve({ id: ASSIGNMENT_UUID }) }
    );
    assert.equal(missingKeyRes.status, 400);
    assert.ok(missingKeyRes.headers.get("Cache-Control")?.includes("no-store"));

    // Invalid newRoomId rejected 400
    const badRoomRes = await reassignAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/${ASSIGNMENT_UUID}/reassign`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Idempotency-Key": "reassign-key-1",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ newRoomId: "not-a-uuid" }),
      }),
      { params: Promise.resolve({ id: ASSIGNMENT_UUID }) }
    );
    assert.equal(badRoomRes.status, 400);

    // Invalid assignment UUID rejected 400
    const badAssignRes = await reassignAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/not-a-uuid/reassign`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Idempotency-Key": "reassign-key-1",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ newRoomId: ROOM_UUID }),
      }),
      { params: Promise.resolve({ id: "not-a-uuid" }) }
    );
    assert.equal(badAssignRes.status, 400);

    // CSRF rejection
    const csrfRes = await reassignAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/${ASSIGNMENT_UUID}/reassign`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Idempotency-Key": "reassign-key-1",
          Origin: "https://evil.example",
          Cookie: cookie,
        },
        body: JSON.stringify({ newRoomId: ROOM_UUID }),
      }),
      { params: Promise.resolve({ id: ASSIGNMENT_UUID }) }
    );
    assert.equal(csrfRes.status, 403);

    // Valid reassignment forwards Idempotency-Key and returns 201
    const okRes = await reassignAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/${ASSIGNMENT_UUID}/reassign`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Idempotency-Key": "reassign-key-valid",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ newRoomId: ROOM_UUID }),
      }),
      { params: Promise.resolve({ id: ASSIGNMENT_UUID }) }
    );
    assert.equal(okRes.status, 201);
    assert.equal(okRes.headers.get("Idempotency-Key"), "reassign-key-valid");
    assert.equal((await okRes.json()).roomId, ROOM_UUID);

    // 403 and 409 forwarding
    const forbiddenRes = await reassignAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/${ASSIGNMENT_UUID}/reassign`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Idempotency-Key": "reassign-key-403",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ newRoomId: FORBIDDEN_UUID }),
      }),
      { params: Promise.resolve({ id: ASSIGNMENT_UUID }) }
    );
    assert.equal(forbiddenRes.status, 403);

    const conflictRes = await reassignAssignmentRoute(
      new Request(`http://localhost:3000/api/room-assignments/${ASSIGNMENT_UUID}/reassign`, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "Idempotency-Key": "reassign-key-409",
          Origin: "http://localhost:3000",
          Cookie: cookie,
        },
        body: JSON.stringify({ newRoomId: CONFLICT_UUID }),
      }),
      { params: Promise.resolve({ id: ASSIGNMENT_UUID }) }
    );
    assert.equal(conflictRes.status, 409);

    // Eligibility: PENDING/CONFIRMED allowed, CHECKED_IN/CHECKED_OUT/CANCELLED/NO_SHOW/RELEASED/OCCUPIED blocked
    const baseAssign = {
      id: ASSIGNMENT_UUID,
      reservationRoomId: "rr-1",
      roomId: ROOM_UUID,
      assignedFrom: "2026-12-10",
      assignedUntil: "2026-12-12",
      status: "ASSIGNED",
    };
    assert.equal(
      canReassignRoomAssignment(baseAssign, {
        id: RESERVATION_UUID,
        propertyId: "p-1",
        status: "PENDING",
        checkInDate: "2026-12-10",
        checkOutDate: "2026-12-12",
      }),
      true
    );
    assert.equal(
      canReassignRoomAssignment(baseAssign, {
        id: RESERVATION_UUID,
        propertyId: "p-1",
        status: "CONFIRMED",
        checkInDate: "2026-12-10",
        checkOutDate: "2026-12-12",
      }),
      true
    );
    for (const blockedStatus of ["CHECKED_IN", "CHECKED_OUT", "CANCELLED", "NO_SHOW"]) {
      assert.equal(
        canReassignRoomAssignment(baseAssign, {
          id: RESERVATION_UUID,
          propertyId: "p-1",
          status: blockedStatus,
          checkInDate: "2026-12-10",
          checkOutDate: "2026-12-12",
        }),
        false
      );
    }

    // Candidate filtering: same property, same room type, active, not OUT_OF_SERVICE/OCCUPIED/currentRoom
    const candidates = getEligibleReplacementRooms(
      [
        { id: ROOM_UUID, propertyId: "p-1", roomTypeId: "rt-1", status: "AVAILABLE", housekeepingStatus: "CLEAN", active: true },
        { id: "r-dirty", propertyId: "p-1", roomTypeId: "rt-1", status: "AVAILABLE", housekeepingStatus: "DIRTY", active: true },
        { id: "r-oos", propertyId: "p-1", roomTypeId: "rt-1", status: "OUT_OF_SERVICE", housekeepingStatus: "CLEAN", active: true },
        { id: "r-inactive", propertyId: "p-1", roomTypeId: "rt-1", status: "AVAILABLE", housekeepingStatus: "CLEAN", active: false },
        { id: "r-other-type", propertyId: "p-1", roomTypeId: "rt-2", status: "AVAILABLE", housekeepingStatus: "CLEAN", active: true },
        { id: "r-other-prop", propertyId: "p-2", roomTypeId: "rt-1", status: "AVAILABLE", housekeepingStatus: "CLEAN", active: true },
      ],
      { id: RESERVATION_UUID, propertyId: "p-1", status: "CONFIRMED", checkInDate: "2026-12-10", checkOutDate: "2026-12-12" },
      { id: "rr-1", roomTypeId: "rt-1", quantity: 1 },
      ROOM_UUID
    );
    assert.deepEqual(candidates.map((c) => c.id), ["r-dirty"]);

    // Verify UI housekeeping warning and uncertainty reconciliation contracts
    const reservationsSource = fs.readFileSync(
      path.join(process.cwd(), "src/app/dashboard/reservations/page.tsx"),
      "utf8"
    );
    assert.match(reservationsSource, /Housekeeping Warning: Room/);
    assert.match(reservationsSource, /Change Room/);
    assert.match(reservationsSource, /do not infer success from room availability alone/i);
    assert.match(
      reservationsSource,
      /Never rotate Idempotency-Key automatically for the same intent/
    );
  });
});
