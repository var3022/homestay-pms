"use client";

import Link from "next/link";
import type {
  CalendarRoom,
  CalendarViewWindow,
} from "@/lib/reservations/calendar";
import {
  buildDateColumns,
  clipAssignedBlockToWindow,
  formatDateHeader,
  formatShortDate,
  getBlockStatusClasses,
} from "@/lib/reservations/calendar";

interface CalendarGridProps {
  rooms: CalendarRoom[];
  startDate: string;
  windowDays: CalendarViewWindow;
  propertyToday: string;
}

function getHousekeepingBadgeClasses(status: CalendarRoom["housekeepingStatus"]): string {
  switch (status) {
    case "DIRTY":
      return "bg-[#fdf3e7] text-[#9a5b13] border-[#edd2ad]";
    case "CLEANING_IN_PROGRESS":
      return "bg-[#edf2fb] text-[#2a4a7f] border-[#c6d6f0]";
    case "CLEAN":
    default:
      return "bg-[#f2f5f1] text-[#495a4f] border-[#dce2da]";
  }
}

export function CalendarGrid({
  rooms,
  startDate,
  windowDays,
  propertyToday,
}: CalendarGridProps) {
  const columns = buildDateColumns(startDate, windowDays);
  const colMinWidthPx = windowDays === 7 ? 110 : windowDays === 14 ? 76 : 48;
  const timelineMinWidthPx = columns.length * colMinWidthPx;

  if (rooms.length === 0) {
    return (
      <div className="rounded-xl border border-[#e3e7df] bg-white p-8 text-center">
        <p className="text-sm font-medium text-[#2f3b33]">
          No rooms found for this property.
        </p>
        <p className="mt-1 text-xs text-[#69766d]">
          Configure rooms under Rooms &amp; Housekeeping to view them on the calendar.
        </p>
      </div>
    );
  }

  return (
    <>
      {/* Desktop / Tablet Horizontal Timeline */}
      <div className="hidden overflow-x-auto rounded-xl border border-[#e2e6de] bg-white shadow-xs md:block">
        <div style={{ minWidth: `${210 + timelineMinWidthPx}px` }}>
          {/* Header Row */}
          <div className="flex border-b border-[#e2e6de] bg-[#f8faf7]">
            <div className="sticky left-0 z-20 flex w-[210px] shrink-0 items-center border-r border-[#e2e6de] bg-[#f8faf7] px-4 py-3">
              <span className="text-xs font-semibold tracking-wider text-[#5a675e] uppercase">
                Room ({rooms.length})
              </span>
            </div>
            <div
              className="grid flex-1"
              style={{
                gridTemplateColumns: `repeat(${columns.length}, minmax(${colMinWidthPx}px, 1fr))`,
              }}
            >
              {columns.map((iso) => {
                const { weekday, dayNum, monthShort } = formatDateHeader(iso);
                const isToday = iso === propertyToday;
                return (
                  <div
                    key={iso}
                    className={`border-r border-[#ecefe9] px-1.5 py-2.5 text-center last:border-r-0 ${
                      isToday ? "bg-[#eaf2ec]" : ""
                    }`}
                  >
                    <div
                      className={`text-[11px] font-medium uppercase ${
                        isToday ? "text-[#294638]" : "text-[#6b786f]"
                      }`}
                    >
                      {weekday}
                    </div>
                    <div
                      className={`mt-0.5 text-sm font-semibold ${
                        isToday ? "text-[#1d362a]" : "text-[#222d26]"
                      }`}
                    >
                      {dayNum}
                    </div>
                    <div className="text-[10px] text-[#7a877e]">{monthShort}</div>
                  </div>
                );
              })}
            </div>
          </div>

          {/* Room Rows */}
          <div className="divide-y divide-[#ecefe9]">
            {rooms.map((room) => {
              const clippedBlocks = room.assignedBlocks
                .map((block) => clipAssignedBlockToWindow(block, startDate, windowDays))
                .filter((item): item is NonNullable<typeof item> => item !== null);
              const isOutOfService = room.status === "OUT_OF_SERVICE";

              return (
                <div key={room.id} className="flex min-h-[68px] items-stretch">
                  {/* Sticky Room Label */}
                  <div
                    className={`sticky left-0 z-10 flex w-[210px] shrink-0 flex-col justify-center border-r border-[#e2e6de] px-4 py-2.5 ${
                      isOutOfService ? "bg-[#fdf7f7]" : "bg-white"
                    }`}
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="text-sm font-semibold text-[#1f2b24]">
                        Room {room.roomNumber}
                      </span>
                      <span
                        className={`rounded border px-1.5 py-0.5 text-[10px] font-medium ${getHousekeepingBadgeClasses(
                          room.housekeepingStatus
                        )}`}
                      >
                        {room.housekeepingStatus}
                      </span>
                    </div>
                    <div className="mt-0.5 truncate text-xs text-[#647269]">
                      {room.roomTypeName}
                      {room.name ? ` · ${room.name}` : ""}
                    </div>
                    {(isOutOfService || !room.active) && (
                      <div className="mt-1 flex flex-wrap gap-1">
                        {isOutOfService && (
                          <span className="rounded bg-[#fae5e5] px-1.5 py-0.5 text-[10px] font-semibold text-[#8c2323]">
                            OUT OF SERVICE
                          </span>
                        )}
                        {!room.active && (
                          <span className="rounded bg-[#eceeed] px-1.5 py-0.5 text-[10px] font-semibold text-[#5a635d]">
                            INACTIVE
                          </span>
                        )}
                      </div>
                    )}
                  </div>

                  {/* Timeline Cells + Overlaid Assignment Bars */}
                  <div className="relative flex-1">
                    <div
                      className="grid h-full"
                      style={{
                        gridTemplateColumns: `repeat(${columns.length}, minmax(${colMinWidthPx}px, 1fr))`,
                      }}
                    >
                      {columns.map((iso) => {
                        const isToday = iso === propertyToday;
                        return (
                          <div
                            key={iso}
                            className={`border-r border-[#f0f3ee] last:border-r-0 ${
                              isOutOfService
                                ? "bg-[#fdf8f8]"
                                : isToday
                                ? "bg-[#f4f8f4]"
                                : "bg-white"
                            }`}
                          />
                        );
                      })}
                    </div>

                    {clippedBlocks.map(
                      ({
                        block,
                        startColIndex,
                        spanCols,
                        startsBeforeWindow,
                        endsAfterWindow,
                      }) => {
                        const leftPct = (startColIndex / columns.length) * 100;
                        const widthPct = (spanCols / columns.length) * 100;
                        const style = getBlockStatusClasses(
                          block.reservationStatus,
                          block.occupyingInventory
                        );

                        return (
                          <div
                            key={block.assignmentId}
                            className="absolute inset-y-2 z-10 px-0.5"
                            style={{
                              left: `${leftPct}%`,
                              width: `${widthPct}%`,
                            }}
                          >
                            <Link
                              href={`/dashboard/reservations?reservationId=${encodeURIComponent(
                                block.reservationId
                              )}`}
                              title={`${block.guestDisplayName} · ${block.assignedFrom} to ${block.assignedUntil} · ${block.bookingSourceName} (${style.label})`}
                              className={`flex h-full w-full flex-col justify-center overflow-hidden rounded-md border px-2 py-1 text-left transition-colors focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#294638] ${style.container} ${
                                startsBeforeWindow ? "rounded-l-none border-l-dashed" : ""
                              } ${endsAfterWindow ? "rounded-r-none border-r-dashed" : ""}`}
                            >
                              <div className="flex items-center justify-between gap-1.5">
                                <span className="truncate text-xs font-semibold">
                                  {startsBeforeWindow ? "← " : ""}
                                  {block.guestDisplayName}
                                  {endsAfterWindow ? " →" : ""}
                                </span>
                                {spanCols >= 2 && (
                                  <span
                                    className={`shrink-0 rounded px-1.5 py-0.5 text-[10px] font-medium ${style.badge}`}
                                  >
                                    {style.label}
                                  </span>
                                )}
                              </div>
                              {spanCols >= 2 && (
                                <div className="truncate text-[10px] opacity-85">
                                  {formatShortDate(block.assignedFrom)} –{" "}
                                  {formatShortDate(block.assignedUntil)} ·{" "}
                                  {block.bookingSourceName}
                                </div>
                              )}
                            </Link>
                          </div>
                        );
                      }
                    )}
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      </div>

      {/* Mobile Card View */}
      <div className="space-y-3 md:hidden">
        {rooms.map((room) => {
          const clippedBlocks = room.assignedBlocks
            .map((block) => clipAssignedBlockToWindow(block, startDate, windowDays))
            .filter((item): item is NonNullable<typeof item> => item !== null);
          const isOutOfService = room.status === "OUT_OF_SERVICE";

          return (
            <div
              key={room.id}
              className="rounded-xl border border-[#e2e6de] bg-white p-4 shadow-xs"
            >
              <div className="flex items-start justify-between gap-2">
                <div>
                  <div className="text-sm font-semibold text-[#1f2b24]">
                    Room {room.roomNumber}
                    {room.name ? ` · ${room.name}` : ""}
                  </div>
                  <div className="text-xs text-[#647269]">{room.roomTypeName}</div>
                </div>
                <div className="flex flex-wrap items-center justify-end gap-1">
                  <span
                    className={`rounded border px-1.5 py-0.5 text-[10px] font-medium ${getHousekeepingBadgeClasses(
                      room.housekeepingStatus
                    )}`}
                  >
                    {room.housekeepingStatus}
                  </span>
                  {isOutOfService && (
                    <span className="rounded bg-[#fae5e5] px-1.5 py-0.5 text-[10px] font-semibold text-[#8c2323]">
                      OUT OF SERVICE
                    </span>
                  )}
                </div>
              </div>

              {clippedBlocks.length === 0 ? (
                <p className="mt-3 text-xs text-[#7a877e]">
                  No room assignments in this window.
                </p>
              ) : (
                <div className="mt-3 space-y-2">
                  {clippedBlocks.map(({ block }) => {
                    const style = getBlockStatusClasses(
                      block.reservationStatus,
                      block.occupyingInventory
                    );
                    return (
                      <Link
                        key={block.assignmentId}
                        href={`/dashboard/reservations?reservationId=${encodeURIComponent(
                          block.reservationId
                        )}`}
                        className={`block rounded-lg border px-3 py-2 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-[#294638] ${style.container}`}
                      >
                        <div className="flex items-center justify-between gap-2">
                          <span className="truncate text-xs font-semibold">
                            {block.guestDisplayName}
                          </span>
                          <span
                            className={`rounded px-1.5 py-0.5 text-[10px] font-medium ${style.badge}`}
                          >
                            {style.label}
                          </span>
                        </div>
                        <div className="mt-0.5 text-[11px] opacity-90">
                          {formatShortDate(block.assignedFrom)} –{" "}
                          {formatShortDate(block.assignedUntil)} ·{" "}
                          {block.bookingSourceName}
                        </div>
                      </Link>
                    );
                  })}
                </div>
              )}
            </div>
          );
        })}
      </div>
    </>
  );
}
