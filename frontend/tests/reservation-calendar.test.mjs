import assert from "node:assert/strict";
import test from "node:test";
import {
  addDaysIso,
  buildDateColumns,
  clipAssignedBlockToWindow,
  computeCalendarSummary,
  diffDaysIso,
  getCalendarWindowEndDate,
} from "../src/lib/reservations/calendar.ts";

test("addDaysIso and diffDaysIso handle month and year boundaries without UTC drift", () => {
  assert.equal(addDaysIso("2026-01-30", 3), "2026-02-02");
  assert.equal(addDaysIso("2026-03-01", -1), "2026-02-28");
  assert.equal(addDaysIso("2024-02-28", 1), "2024-02-29");
  assert.equal(diffDaysIso("2026-05-01", "2026-05-14"), 13);
  assert.equal(getCalendarWindowEndDate("2026-05-01", 7), "2026-05-07");
  assert.equal(getCalendarWindowEndDate("2026-05-01", 14), "2026-05-14");
  assert.equal(getCalendarWindowEndDate("2026-05-01", 30), "2026-05-30");
  assert.equal(buildDateColumns("2026-05-01", 7).length, 7);
});

test("clipAssignedBlockToWindow clips half-open intervals and marks overflow edges", () => {
  const baseBlock = {
    assignmentId: "a1",
    reservationId: "r1",
    reservationRoomId: "rr1",
    guestId: "g1",
    guestDisplayName: "Aarav Mehta",
    assignedFrom: "2026-04-29",
    assignedUntil: "2026-05-04",
    checkInDate: "2026-04-29",
    checkOutDate: "2026-05-04",
    reservationStatus: "CHECKED_IN",
    bookingSourceName: "Direct",
    occupyingInventory: true,
  };

  // Window [May 1, May 8) -> clips [Apr 29, May 4) to [May 1, May 4): col 0, span 3
  const clippedLeft = clipAssignedBlockToWindow(baseBlock, "2026-05-01", 7);
  assert.ok(clippedLeft);
  assert.equal(clippedLeft.startColIndex, 0);
  assert.equal(clippedLeft.spanCols, 3);
  assert.equal(clippedLeft.startsBeforeWindow, true);
  assert.equal(clippedLeft.endsAfterWindow, false);

  // Same-day turnover: block ending May 1 is outside [May 1, May 8)
  const endedAtStart = clipAssignedBlockToWindow(
    { ...baseBlock, assignedFrom: "2026-04-28", assignedUntil: "2026-05-01" },
    "2026-05-01",
    7
  );
  assert.equal(endedAtStart, null);

  // Block starting May 8 is outside [May 1, May 8)
  const startsAtEndExclusive = clipAssignedBlockToWindow(
    { ...baseBlock, assignedFrom: "2026-05-08", assignedUntil: "2026-05-10" },
    "2026-05-01",
    7
  );
  assert.equal(startsAtEndExclusive, null);

  // Block spanning across both edges of 7-day window
  const spansBoth = clipAssignedBlockToWindow(
    { ...baseBlock, assignedFrom: "2026-04-28", assignedUntil: "2026-05-10" },
    "2026-05-01",
    7
  );
  assert.ok(spansBoth);
  assert.equal(spansBoth.startColIndex, 0);
  assert.equal(spansBoth.spanCols, 7);
  assert.equal(spansBoth.startsBeforeWindow, true);
  assert.equal(spansBoth.endsAfterWindow, true);
});

test("computeCalendarSummary counts only occupyingInventory blocks and bookable rooms", () => {
  const summary = computeCalendarSummary(
    {
      propertyId: "p1",
      startDate: "2026-05-01",
      endDate: "2026-05-07",
      propertyToday: "2026-05-01",
      timezone: "Asia/Kolkata",
      rooms: [
        {
          id: "rm1",
          roomNumber: "101",
          name: null,
          floor: "1",
          roomTypeId: "rt1",
          roomTypeName: "Deluxe",
          roomTypeCode: "DLX",
          status: "AVAILABLE",
          housekeepingStatus: "CLEAN",
          active: true,
          assignedBlocks: [
            {
              assignmentId: "a1",
              reservationId: "r1",
              reservationRoomId: "rr1",
              guestId: "g1",
              guestDisplayName: "Historical",
              assignedFrom: "2026-05-01",
              assignedUntil: "2026-05-03",
              checkInDate: "2026-05-01",
              checkOutDate: "2026-05-03",
              reservationStatus: "CHECKED_OUT",
              bookingSourceName: "Direct",
              occupyingInventory: false,
            },
            {
              assignmentId: "a2",
              reservationId: "r2",
              reservationRoomId: "rr2",
              guestId: "g2",
              guestDisplayName: "Current",
              assignedFrom: "2026-05-03",
              assignedUntil: "2026-05-06",
              checkInDate: "2026-05-03",
              checkOutDate: "2026-05-06",
              reservationStatus: "CHECKED_IN",
              bookingSourceName: "Direct",
              occupyingInventory: true,
            },
          ],
        },
        {
          id: "rm2",
          roomNumber: "102",
          name: null,
          floor: "1",
          roomTypeId: "rt1",
          roomTypeName: "Deluxe",
          roomTypeCode: "DLX",
          status: "OUT_OF_SERVICE",
          housekeepingStatus: "DIRTY",
          active: true,
          assignedBlocks: [],
        },
      ],
      unassignedBookings: [],
    },
    7
  );

  assert.equal(summary.activeRoomsCount, 2);
  assert.equal(summary.outOfServiceCount, 1);
  assert.equal(summary.occupiedRoomNights, 3);
  assert.equal(summary.totalAvailableRoomNights, 7);
  assert.equal(summary.unassignedBookingsCount, 0);
});

test("year-end 7/14/30-day window navigation and clipping cross year boundary cleanly", () => {
  assert.equal(getCalendarWindowEndDate("2026-12-28", 7), "2027-01-03");
  assert.equal(getCalendarWindowEndDate("2026-12-28", 14), "2027-01-10");
  assert.equal(getCalendarWindowEndDate("2026-12-28", 30), "2027-01-26");

  const cols = buildDateColumns("2026-12-28", 30);
  assert.equal(cols.length, 30);
  assert.equal(cols[0], "2026-12-28");
  assert.equal(cols[4], "2027-01-01");
  assert.equal(cols[29], "2027-01-26");

  const clipped = clipAssignedBlockToWindow(
    {
      assignmentId: "a-ny",
      reservationId: "r-ny",
      reservationRoomId: "rr-ny",
      guestId: "g-ny",
      guestDisplayName: "New Year Guest",
      assignedFrom: "2026-12-30",
      assignedUntil: "2027-01-03",
      checkInDate: "2026-12-30",
      checkOutDate: "2027-01-03",
      reservationStatus: "CONFIRMED",
      bookingSourceName: "Direct",
      occupyingInventory: true,
    },
    "2026-12-28",
    30
  );
  assert.ok(clipped);
  assert.equal(clipped.startColIndex, 2);
  assert.equal(clipped.spanCols, 4);
  assert.equal(clipped.startsBeforeWindow, false);
  assert.equal(clipped.endsAfterWindow, false);
});
