"use client";

import Link from "next/link";
import { useCallback, useEffect, useMemo, useState } from "react";
import { StaffHeader } from "@/app/dashboard/StaffHeader";
import { CalendarGrid } from "@/app/dashboard/calendar/CalendarGrid";
import type { PhysicalRoom } from "@/lib/dashboard/metrics";
import { getTodayInPropertyTimezone } from "@/lib/dashboard/metrics";
import type {
  CalendarViewWindow,
  ReservationCalendarResponse,
} from "@/lib/reservations/calendar";
import {
  addDaysIso,
  computeCalendarSummary,
  formatShortDate,
  getBlockStatusClasses,
  getCalendarWindowEndDate,
} from "@/lib/reservations/calendar";

async function readJsonError(response: Response, fallback: string): Promise<string> {
  try {
    const body = (await response.json()) as {
      message?: string;
      error?: string;
    };
    return body.message || body.error || fallback;
  } catch {
    return fallback;
  }
}

export default function ReservationCalendarPage() {
  const [propertyId, setPropertyId] = useState<string | null>(null);
  const [startDate, setStartDate] = useState<string>(() =>
    getTodayInPropertyTimezone()
  );
  const [windowDays, setWindowDays] = useState<CalendarViewWindow>(14);
  const [roomTypeFilter, setRoomTypeFilter] = useState<string>("ALL");
  const [roomQuery, setRoomQuery] = useState<string>("");

  const [calendar, setCalendar] = useState<ReservationCalendarResponse | null>(
    null
  );
  const [loading, setLoading] = useState<boolean>(true);
  const [error, setError] = useState<string | null>(null);
  const [refreshTick, setRefreshTick] = useState<number>(0);

  const endDate = useMemo(
    () => getCalendarWindowEndDate(startDate, windowDays),
    [startDate, windowDays]
  );

  // Resolve propertyId from URL param or /api/rooms
  useEffect(() => {
    let active = true;
    async function resolveProperty() {
      try {
        const params = new URLSearchParams(window.location.search);
        const queryPropertyId = params.get("propertyId");
        if (queryPropertyId) {
          if (active) setPropertyId(queryPropertyId);
          return;
        }

        const res = await fetch("/api/rooms", { cache: "no-store" });
        if (!res.ok) {
          const msg = await readJsonError(
            res,
            "Unable to resolve property for calendar."
          );
          if (active) {
            setError(msg);
            setLoading(false);
          }
          return;
        }
        const rooms = (await res.json()) as PhysicalRoom[];
        const resolved = rooms.find((r) => Boolean(r.propertyId))?.propertyId;
        if (!resolved) {
          if (active) {
            setError("No rooms or property configured for this staff session.");
            setLoading(false);
          }
          return;
        }
        if (active) setPropertyId(resolved);
      } catch {
        if (active) {
          setError("Network error while resolving property.");
          setLoading(false);
        }
      }
    }
    resolveProperty();
    return () => {
      active = false;
    };
  }, []);

  useEffect(() => {
    if (!propertyId) return;
    let active = true;
    const url = `/api/properties/${encodeURIComponent(
      propertyId
    )}/reservation-calendar?startDate=${encodeURIComponent(
      startDate
    )}&endDate=${encodeURIComponent(endDate)}`;

    fetch(url, { cache: "no-store" })
      .then(async (res) => {
        if (!active) return;
        if (!res.ok) {
          const msg = await readJsonError(
            res,
            "Failed to load reservation calendar."
          );
          if (active) {
            setError(msg);
            setCalendar(null);
            setLoading(false);
          }
          return;
        }
        const data = (await res.json()) as ReservationCalendarResponse;
        if (active) {
          setError(null);
          setCalendar(data);
          setLoading(false);
        }
      })
      .catch(() => {
        if (active) {
          setError("Network error while loading reservation calendar.");
          setCalendar(null);
          setLoading(false);
        }
      });

    return () => {
      active = false;
    };
  }, [propertyId, startDate, endDate, refreshTick]);

  const handleRefresh = useCallback(() => {
    setLoading(true);
    setError(null);
    setRefreshTick((tick) => tick + 1);
  }, []);

  const roomTypes = useMemo(() => {
    if (!calendar) return [];
    const map = new Map<string, string>();
    for (const room of calendar.rooms) {
      if (!map.has(room.roomTypeId)) {
        map.set(room.roomTypeId, room.roomTypeName);
      }
    }
    return Array.from(map.entries()).map(([id, name]) => ({ id, name }));
  }, [calendar]);

  const filteredRooms = useMemo(() => {
    if (!calendar) return [];
    const q = roomQuery.trim().toLowerCase();
    return calendar.rooms.filter((room) => {
      if (roomTypeFilter !== "ALL" && room.roomTypeId !== roomTypeFilter) {
        return false;
      }
      if (!q) return true;
      return (
        room.roomNumber.toLowerCase().includes(q) ||
        (room.name && room.name.toLowerCase().includes(q)) ||
        room.roomTypeName.toLowerCase().includes(q)
      );
    });
  }, [calendar, roomTypeFilter, roomQuery]);

  const summary = useMemo(() => {
    if (!calendar) return null;
    return computeCalendarSummary(calendar, windowDays);
  }, [calendar, windowDays]);

  const propertyToday = calendar?.propertyToday ?? getTodayInPropertyTimezone();

  return (
    <div className="min-h-screen bg-[#f6f7f4] text-[#222d26]">
      <StaffHeader />

      <main className="mx-auto max-w-[1440px] space-y-6 px-4 py-6 sm:px-6 lg:px-8">
        <div>
          <h1 className="text-2xl font-semibold text-[#1f2b24]">
            Reservation Calendar
          </h1>
          <p className="mt-1 text-sm text-[#647269]">
            Read-only room occupancy timeline &amp; unassigned demand
          </p>
        </div>
        {/* Top Breadcrumb + Quick Actions */}
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div className="flex items-center gap-2 text-xs text-[#616e66]">
            <Link
              href="/dashboard"
              className="rounded-md border border-[#dde2da] bg-white px-3 py-1.5 font-medium text-[#294638] hover:bg-[#f0f4ef]"
            >
              ← Dashboard
            </Link>
            <Link
              href="/dashboard/reservations"
              className="rounded-md border border-[#dde2da] bg-white px-3 py-1.5 font-medium text-[#294638] hover:bg-[#f0f4ef]"
            >
              Manage Reservations
            </Link>
            <Link
              href="/dashboard/rooms"
              className="rounded-md border border-[#dde2da] bg-white px-3 py-1.5 font-medium text-[#294638] hover:bg-[#f0f4ef]"
            >
              Rooms &amp; Housekeeping
            </Link>
          </div>
          {calendar && (
            <span className="text-xs text-[#647269]">
              Property Timezone: <strong>{calendar.timezone}</strong> · Today:{" "}
              <strong>{calendar.propertyToday}</strong>
            </span>
          )}
        </div>

        {/* Summary Cards */}
        {summary && (
          <section className="grid grid-cols-2 gap-3 sm:grid-cols-4">
            <div className="rounded-xl border border-[#e2e6de] bg-white p-4">
              <p className="text-xs font-medium text-[#66746b]">Active Rooms</p>
              <p className="mt-1 text-2xl font-semibold text-[#1f2b24]">
                {summary.activeRoomsCount}
              </p>
              <p className="mt-0.5 text-[11px] text-[#7a877e]">
                {summary.outOfServiceCount} out of service
              </p>
            </div>
            <div className="rounded-xl border border-[#e2e6de] bg-white p-4">
              <p className="text-xs font-medium text-[#66746b]">
                Occupied Room-Nights
              </p>
              <p className="mt-1 text-2xl font-semibold text-[#294638]">
                {summary.occupiedRoomNights}
              </p>
              <p className="mt-0.5 text-[11px] text-[#7a877e]">
                of {summary.totalAvailableRoomNights} bookable nights
              </p>
            </div>
            <div className="rounded-xl border border-[#e2e6de] bg-white p-4">
              <p className="text-xs font-medium text-[#66746b]">
                Unassigned Bookings
              </p>
              <p
                className={`mt-1 text-2xl font-semibold ${
                  summary.unassignedBookingsCount > 0
                    ? "text-[#9a5b13]"
                    : "text-[#1f2b24]"
                }`}
              >
                {summary.unassignedBookingsCount}
              </p>
              <p className="mt-0.5 text-[11px] text-[#7a877e]">
                overlapping this {windowDays}-day window
              </p>
            </div>
            <div className="rounded-xl border border-[#e2e6de] bg-white p-4">
              <p className="text-xs font-medium text-[#66746b]">Date Window</p>
              <p className="mt-1 text-base font-semibold text-[#1f2b24]">
                {formatShortDate(startDate)} – {formatShortDate(endDate)}
              </p>
              <p className="mt-0.5 text-[11px] text-[#7a877e]">
                {windowDays} days inclusive
              </p>
            </div>
          </section>
        )}

        {/* Controls Bar */}
        <section className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[#e2e6de] bg-white p-4">
          <div className="flex flex-wrap items-center gap-2">
            <button
              type="button"
              onClick={() => setStartDate(addDaysIso(startDate, -windowDays))}
              className="rounded-lg border border-[#d6ddd4] bg-white px-3 py-1.5 text-xs font-medium text-[#294638] hover:bg-[#f2f5f1]"
            >
              ← Prev {windowDays}d
            </button>
            <button
              type="button"
              onClick={() => setStartDate(propertyToday)}
              className="rounded-lg border border-[#294638] bg-[#294638] px-3 py-1.5 text-xs font-semibold text-white hover:bg-[#213a2e]"
            >
              Today
            </button>
            <button
              type="button"
              onClick={() => setStartDate(addDaysIso(startDate, windowDays))}
              className="rounded-lg border border-[#d6ddd4] bg-white px-3 py-1.5 text-xs font-medium text-[#294638] hover:bg-[#f2f5f1]"
            >
              Next {windowDays}d →
            </button>

            <label className="ml-1 flex items-center gap-1.5 text-xs text-[#59675e]">
              <span>From</span>
              <input
                type="date"
                value={startDate}
                onChange={(e) => {
                  if (e.target.value) setStartDate(e.target.value);
                }}
                className="rounded-lg border border-[#d6ddd4] bg-white px-2.5 py-1.5 text-xs text-[#222d26]"
              />
            </label>
          </div>

          <div className="flex flex-wrap items-center gap-2">
            <div className="inline-flex rounded-lg border border-[#d6ddd4] bg-[#f8faf7] p-0.5">
              {([7, 14, 30] as CalendarViewWindow[]).map((days) => (
                <button
                  key={days}
                  type="button"
                  onClick={() => setWindowDays(days)}
                  className={`rounded-md px-3 py-1 text-xs font-medium transition-colors ${
                    windowDays === days
                      ? "bg-[#294638] text-white"
                      : "text-[#4c5b52] hover:text-[#222d26]"
                  }`}
                >
                  {days}d
                </button>
              ))}
            </div>

            <select
              value={roomTypeFilter}
              onChange={(e) => setRoomTypeFilter(e.target.value)}
              aria-label="Filter by room type"
              className="rounded-lg border border-[#d6ddd4] bg-white px-2.5 py-1.5 text-xs text-[#222d26]"
            >
              <option value="ALL">All room types</option>
              {roomTypes.map((rt) => (
                <option key={rt.id} value={rt.id}>
                  {rt.name}
                </option>
              ))}
            </select>

            <input
              type="search"
              value={roomQuery}
              onChange={(e) => setRoomQuery(e.target.value)}
              placeholder="Filter room..."
              className="w-36 rounded-lg border border-[#d6ddd4] bg-white px-2.5 py-1.5 text-xs text-[#222d26] placeholder:text-[#8b968e]"
            />

            <button
              type="button"
              onClick={handleRefresh}
              disabled={loading || !propertyId}
              className="rounded-lg border border-[#d6ddd4] bg-white px-3 py-1.5 text-xs font-medium text-[#294638] hover:bg-[#f2f5f1] disabled:opacity-50"
            >
              Refresh
            </button>
          </div>
        </section>

        {/* Legend */}
        <div className="flex flex-wrap items-center gap-3 text-xs text-[#59675e]">
          <span className="font-medium text-[#37453c]">Legend:</span>
          {(
            [
              ["CHECKED_IN", true],
              ["CONFIRMED", true],
              ["PENDING", true],
              ["CHECKED_OUT", false],
            ] as const
          ).map(([status, occupying]) => {
            const style = getBlockStatusClasses(status, occupying);
            return (
              <span
                key={status}
                className={`inline-flex items-center rounded border px-2 py-0.5 text-[11px] font-medium ${style.container}`}
              >
                {style.label}
              </span>
            );
          })}
          <span className="inline-flex items-center gap-1.5 rounded border border-[#dce2da] bg-[#eaf2ec] px-2 py-0.5 text-[11px] font-medium text-[#294638]">
            Today ({propertyToday})
          </span>
        </div>

        {/* Error State */}
        {error && (
          <div className="rounded-xl border border-[#e8c4c4] bg-[#fdf4f4] p-4 text-sm text-[#8a2626]">
            {error}
          </div>
        )}

        {/* Loading State */}
        {loading && (
          <div className="rounded-xl border border-[#e2e6de] bg-white p-10 text-center text-sm text-[#647269]">
            Loading reservation calendar...
          </div>
        )}

        {/* Calendar Grid */}
        {!loading && !error && calendar && (
          <CalendarGrid
            rooms={filteredRooms}
            startDate={calendar.startDate}
            windowDays={windowDays}
            propertyToday={calendar.propertyToday}
          />
        )}

        {/* Unassigned Bookings Panel */}
        {!loading && !error && calendar && (
          <section className="rounded-xl border border-[#e2e6de] bg-white p-5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div>
                <h2 className="text-base font-semibold text-[#1f2b24]">
                  Unassigned Room Demand
                </h2>
                <p className="text-xs text-[#647269]">
                  Active reservations with uncovered room-nights in this window.
                  Assign physical rooms in Reservations.
                </p>
              </div>
              <Link
                href="/dashboard/reservations"
                className="rounded-lg border border-[#d6ddd4] bg-[#f8faf7] px-3 py-1.5 text-xs font-medium text-[#294638] hover:bg-[#eef2ec]"
              >
                Open Reservations →
              </Link>
            </div>

            {calendar.unassignedBookings.length === 0 ? (
              <p className="mt-4 rounded-lg bg-[#f6f8f5] px-4 py-3 text-xs text-[#5e6c63]">
                All active reservation room-nights in this window are assigned to
                physical rooms.
              </p>
            ) : (
              <div className="mt-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-3">
                {calendar.unassignedBookings.map((booking) => {
                  const statusStyle = getBlockStatusClasses(
                    booking.reservationStatus,
                    true
                  );
                  return (
                    <div
                      key={booking.reservationRoomId}
                      className="rounded-lg border border-[#e6dcd0] bg-[#fffcf7] p-3.5"
                    >
                      <div className="flex items-start justify-between gap-2">
                        <div>
                          <p className="text-sm font-semibold text-[#1f2b24]">
                            {booking.guestDisplayName}
                          </p>
                          <p className="text-xs text-[#647269]">
                            {booking.roomTypeName} · {booking.activeQuantity} room
                            {booking.activeQuantity === 1 ? "" : "s"}
                          </p>
                        </div>
                        <span
                          className={`rounded px-2 py-0.5 text-[10px] font-semibold ${statusStyle.badge}`}
                        >
                          {statusStyle.label}
                        </span>
                      </div>

                      <p className="mt-2 text-xs text-[#4b5850]">
                        Stay: {formatShortDate(booking.checkInDate)} –{" "}
                        {formatShortDate(booking.checkOutDate)} ·{" "}
                        {booking.bookingSourceName}
                      </p>

                      <div className="mt-2 space-y-1">
                        {booking.uncoveredRanges.map((range) => (
                          <div
                            key={`${range.startDate}_${range.endDateExclusive}`}
                            className="rounded bg-[#faeed7] px-2 py-1 text-[11px] font-medium text-[#704b10]"
                          >
                            {formatShortDate(range.startDate)} –{" "}
                            {formatShortDate(range.endDateExclusive)}:{" "}
                            {range.unassignedQuantity} unassigned room
                            {range.unassignedQuantity === 1 ? "" : "s"}
                          </div>
                        ))}
                      </div>

                      <div className="mt-3">
                        <Link
                          href={`/dashboard/reservations?reservationId=${encodeURIComponent(
                            booking.reservationId
                          )}`}
                          className="text-xs font-semibold text-[#294638] hover:underline"
                        >
                          Assign in Reservations →
                        </Link>
                      </div>
                    </div>
                  );
                })}
              </div>
            )}
          </section>
        )}
      </main>
    </div>
  );
}
