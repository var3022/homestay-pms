import type {
  HousekeepingStatus,
  ReservationStatus,
  RoomStatus,
} from "@/lib/dashboard/metrics";

export type CalendarViewWindow = 7 | 14 | 30;

export interface CalendarAssignedBlock {
  assignmentId: string;
  reservationId: string;
  reservationRoomId: string;
  guestId: string;
  guestDisplayName: string;
  assignedFrom: string;
  assignedUntil: string;
  checkInDate: string;
  checkOutDate: string;
  reservationStatus: ReservationStatus;
  bookingSourceName: string;
  occupyingInventory: boolean;
}

export interface CalendarRoom {
  id: string;
  roomNumber: string;
  name: string | null;
  floor: string | null;
  roomTypeId: string;
  roomTypeName: string;
  roomTypeCode: string;
  status: RoomStatus;
  housekeepingStatus: HousekeepingStatus;
  active: boolean;
  assignedBlocks: CalendarAssignedBlock[];
}

export interface UncoveredDateRange {
  startDate: string;
  endDateExclusive: string;
  unassignedQuantity: number;
}

export interface UnassignedBooking {
  reservationId: string;
  reservationRoomId: string;
  guestId: string;
  guestDisplayName: string;
  roomTypeId: string;
  roomTypeName: string;
  checkInDate: string;
  checkOutDate: string;
  activeQuantity: number;
  reservationStatus: ReservationStatus;
  bookingSourceName: string;
  uncoveredRanges: UncoveredDateRange[];
}

export interface ReservationCalendarResponse {
  propertyId: string;
  startDate: string;
  endDate: string;
  propertyToday: string;
  timezone: string;
  rooms: CalendarRoom[];
  unassignedBookings: UnassignedBooking[];
}

export interface ClippedAssignedBlock {
  block: CalendarAssignedBlock;
  startColIndex: number;
  spanCols: number;
  startsBeforeWindow: boolean;
  endsAfterWindow: boolean;
}

function parseIsoParts(iso: string): { year: number; month: number; day: number } {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(iso.trim());
  if (!match) {
    throw new Error(`Invalid ISO date string: ${iso}`);
  }
  return {
    year: Number(match[1]),
    month: Number(match[2]),
    day: Number(match[3]),
  };
}

function toUtcEpochDays(iso: string): number {
  const { year, month, day } = parseIsoParts(iso);
  return Math.floor(Date.UTC(year, month - 1, day) / 86_400_000);
}

export function addDaysIso(iso: string, days: number): string {
  const { year, month, day } = parseIsoParts(iso);
  const dt = new Date(Date.UTC(year, month - 1, day + days));
  const y = dt.getUTCFullYear();
  const m = String(dt.getUTCMonth() + 1).padStart(2, "0");
  const d = String(dt.getUTCDate()).padStart(2, "0");
  return `${y}-${m}-${d}`;
}

export function diffDaysIso(startIso: string, endIso: string): number {
  return toUtcEpochDays(endIso) - toUtcEpochDays(startIso);
}

export function getCalendarWindowEndDate(
  startDate: string,
  days: CalendarViewWindow
): string {
  return addDaysIso(startDate, days - 1);
}

export function buildDateColumns(startDate: string, days: number): string[] {
  const cols: string[] = [];
  for (let i = 0; i < days; i += 1) {
    cols.push(addDaysIso(startDate, i));
  }
  return cols;
}

export function formatDateHeader(iso: string): {
  weekday: string;
  dayNum: string;
  monthShort: string;
} {
  const { year, month, day } = parseIsoParts(iso);
  const dt = new Date(Date.UTC(year, month - 1, day));
  const weekday = new Intl.DateTimeFormat("en-US", {
    weekday: "short",
    timeZone: "UTC",
  }).format(dt);
  const monthShort = new Intl.DateTimeFormat("en-US", {
    month: "short",
    timeZone: "UTC",
  }).format(dt);
  return {
    weekday,
    dayNum: String(day).padStart(2, "0"),
    monthShort,
  };
}

export function formatShortDate(iso: string): string {
  const { dayNum, monthShort } = formatDateHeader(iso);
  return `${dayNum} ${monthShort}`;
}

export function clipAssignedBlockToWindow(
  block: CalendarAssignedBlock,
  windowStart: string,
  windowDays: number
): ClippedAssignedBlock | null {
  const windowEndExclusive = addDaysIso(windowStart, windowDays);
  const clippedStart =
    block.assignedFrom > windowStart ? block.assignedFrom : windowStart;
  const clippedEndExclusive =
    block.assignedUntil < windowEndExclusive
      ? block.assignedUntil
      : windowEndExclusive;

  if (clippedStart >= clippedEndExclusive) {
    return null;
  }

  return {
    block,
    startColIndex: diffDaysIso(windowStart, clippedStart),
    spanCols: diffDaysIso(clippedStart, clippedEndExclusive),
    startsBeforeWindow: block.assignedFrom < windowStart,
    endsAfterWindow: block.assignedUntil > windowEndExclusive,
  };
}

export function getBlockStatusClasses(
  status: ReservationStatus,
  occupyingInventory: boolean
): {
  container: string;
  badge: string;
  label: string;
} {
  if (!occupyingInventory || status === "CHECKED_OUT") {
    return {
      container:
        "border-[#cfd6cf] bg-[#eef1ed] text-[#4e5b52] hover:bg-[#e5e9e3]",
      badge: "bg-[#dfe4de] text-[#4e5b52]",
      label: "Checked Out",
    };
  }
  switch (status) {
    case "CHECKED_IN":
      return {
        container:
          "border-[#294638] bg-[#294638] text-white hover:bg-[#213a2e]",
        badge: "bg-white/20 text-white",
        label: "Checked In",
      };
    case "CONFIRMED":
      return {
        container:
          "border-[#6f977f] bg-[#e4efe7] text-[#1f3b2d] hover:bg-[#d7e8dc]",
        badge: "bg-[#c8decb] text-[#1f3b2d]",
        label: "Confirmed",
      };
    case "PENDING":
      return {
        container:
          "border-[#d9a84e] bg-[#fdf4df] text-[#6d4c11] hover:bg-[#faeccb]",
        badge: "bg-[#f5e1b5] text-[#6d4c11]",
        label: "Pending",
      };
    default:
      return {
        container:
          "border-[#cfd6cf] bg-[#eef1ed] text-[#4e5b52]",
        badge: "bg-[#dfe4de] text-[#4e5b52]",
        label: status,
      };
  }
}

export function computeCalendarSummary(
  calendar: ReservationCalendarResponse,
  windowDays: number
): {
  activeRoomsCount: number;
  outOfServiceCount: number;
  occupiedRoomNights: number;
  totalAvailableRoomNights: number;
  unassignedBookingsCount: number;
} {
  const activeRooms = calendar.rooms.filter((r) => r.active);
  const outOfServiceCount = activeRooms.filter(
    (r) => r.status === "OUT_OF_SERVICE"
  ).length;
  const bookableRoomsCount = activeRooms.filter(
    (r) => r.status !== "OUT_OF_SERVICE"
  ).length;

  let occupiedRoomNights = 0;
  for (const room of calendar.rooms) {
    for (const block of room.assignedBlocks) {
      if (!block.occupyingInventory) continue;
      const clipped = clipAssignedBlockToWindow(
        block,
        calendar.startDate,
        windowDays
      );
      if (clipped) {
        occupiedRoomNights += clipped.spanCols;
      }
    }
  }

  return {
    activeRoomsCount: activeRooms.length,
    outOfServiceCount,
    occupiedRoomNights,
    totalAvailableRoomNights: bookableRoomsCount * windowDays,
    unassignedBookingsCount: calendar.unassignedBookings.length,
  };
}
