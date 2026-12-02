import type { FolioFinancialSummaryResponse } from "@/lib/billing/folio";
import { toAmountNumber } from "@/lib/billing/folio";

export interface LifecycleReservation {
  id: string;
  propertyId?: string;
  status: string;
  bookingSourceId?: string;
  checkInDate: string;
  checkOutDate: string;
}

export interface LifecycleBookingSource {
  id: string;
  code: string;
  name?: string;
}

export interface LifecycleReservationRoom {
  id: string;
  roomTypeId?: string;
  quantity: number;
  cancelledQuantity?: number;
}

export interface LifecycleRoomAssignment {
  id: string;
  reservationRoomId: string;
  roomId: string;
  assignedFrom: string;
  assignedUntil: string;
  status: string;
}

export interface LifecyclePhysicalRoom {
  id: string;
  propertyId?: string;
  roomTypeId?: string;
  roomNumber?: string;
  name?: string | null;
  status?: string | null;
  housekeepingStatus?: string | null;
  active?: boolean;
}

const CANCELLABLE_STATUSES = new Set(["PENDING", "CONFIRMED"]);
const RELEASABLE_RESERVATION_STATUSES = new Set(["PENDING", "CONFIRMED"]);

/**
 * Determines whether a reservation can be cancelled locally by staff.
 * Mirrors ReservationServiceImpl.cancelReservation:
 * - Only DIRECT booking source may be cancelled locally (OTA bookings rejected).
 * - Only PENDING or CONFIRMED reservations may be cancelled (not CHECKED_IN, CHECKED_OUT, CANCELLED, NO_SHOW).
 */
export function canCancelReservation(
  reservation: LifecycleReservation | null | undefined,
  bookingSource: LifecycleBookingSource | null | undefined
): boolean {
  if (!reservation || !bookingSource) return false;
  if (bookingSource.code?.toUpperCase() !== "DIRECT") return false;
  return CANCELLABLE_STATUSES.has(reservation.status);
}

/**
 * Checks whether a folio has posted financial activity that would require
 * separate authorized accounting handling if the reservation is cancelled.
 * Reservation cancellation does NOT refund payments or reverse posted folio entries.
 */
export function hasPostedFolioTransactions(
  summary: FolioFinancialSummaryResponse | null | undefined,
  hasFolio = false
): boolean {
  if (!summary) {
    return hasFolio;
  }
  return (
    toAmountNumber(summary.advanceReceiptsTotal) > 0 ||
    toAmountNumber(summary.postedEarnedCharges) > 0 ||
    toAmountNumber(summary.depositApplicationsTotal) > 0 ||
    toAmountNumber(summary.directArCollectionsTotal ?? 0) > 0 ||
    toAmountNumber(summary.unappliedDepositLiability) > 0 ||
    toAmountNumber(summary.actualOutstandingReceivable) > 0 ||
    toAmountNumber(summary.draftIncidentals) > 0
  );
}

export interface ReleaseAssignmentEligibility {
  allowed: boolean;
  reason?: string;
}

/**
 * Evaluates whether an individual physical room assignment can be released
 * under RoomAssignmentServiceImpl.releaseRoomAssignment rules:
 * 1. Assignment status must be ASSIGNED (not RELEASED).
 * 2. Reservation must be in PENDING or CONFIRMED status (not CHECKED_IN / terminal).
 * 3. Assigned physical room must not be OCCUPIED.
 * 4. Releasing must not leave active assigned count below requiredQuantity on any night
 *    of [assignedFrom, assignedUntil).
 */
export function evaluateRoomAssignmentReleaseEligibility(
  assignment: LifecycleRoomAssignment,
  reservation: LifecycleReservation | null | undefined,
  physicalRoom?: LifecyclePhysicalRoom | null,
  reservationRoom?: LifecycleReservationRoom | null,
  allRoomAssignments?: LifecycleRoomAssignment[]
): ReleaseAssignmentEligibility {
  if (assignment.status !== "ASSIGNED") {
    return {
      allowed: false,
      reason: "Room assignment is already released.",
    };
  }

  if (!reservation) {
    return {
      allowed: false,
      reason: "Reservation context is unavailable.",
    };
  }

  if (reservation.status === "CHECKED_IN") {
    return {
      allowed: false,
      reason:
        "Cannot release room assignment while reservation is CHECKED_IN. Use checkout instead.",
    };
  }

  if (!RELEASABLE_RESERVATION_STATUSES.has(reservation.status)) {
    return {
      allowed: false,
      reason: `Cannot release room assignment for reservation in ${reservation.status} status.`,
    };
  }

  if (physicalRoom?.status === "OCCUPIED") {
    return {
      allowed: false,
      reason: "Cannot release room assignment while the physical room is OCCUPIED.",
    };
  }

  if (reservationRoom && allRoomAssignments) {
    const requiredQuantity = Math.max(
      0,
      reservationRoom.quantity - (reservationRoom.cancelledQuantity ?? 0)
    );

    if (requiredQuantity > 0 && assignment.assignedFrom < assignment.assignedUntil) {
      const start = new Date(`${assignment.assignedFrom}T00:00:00Z`);
      const end = new Date(`${assignment.assignedUntil}T00:00:00Z`);
      const sameRoomAssignments = allRoomAssignments.filter(
        (a) =>
          a.id !== assignment.id &&
          a.reservationRoomId === reservationRoom.id &&
          a.status === "ASSIGNED"
      );

      for (
        let d = new Date(start.getTime());
        d < end;
        d.setUTCDate(d.getUTCDate() + 1)
      ) {
        const dayStr = d.toISOString().slice(0, 10);
        const activeCountOnDate = sameRoomAssignments.filter(
          (a) => a.assignedFrom <= dayStr && dayStr < a.assignedUntil
        ).length;

        if (activeCountOnDate < requiredQuantity) {
          return {
            allowed: false,
            reason: `Releasing would leave insufficient room coverage on ${dayStr} (required ${requiredQuantity}, remaining ${activeCountOnDate}). Assign a replacement or reduce quantity first.`,
          };
        }
      }
    }
  }

  return { allowed: true };
}

/**
 * Determines whether a physical room assignment is eligible for pre-check-in
 * atomic room reassignment (Change Room):
 * - Assignment must be ASSIGNED (not RELEASED).
 * - Reservation must be PENDING or CONFIRMED (checked-in room moves are excluded).
 * - Assigned physical room must not be OCCUPIED.
 */
export function canReassignRoomAssignment(
  assignment: LifecycleRoomAssignment | null | undefined,
  reservation: LifecycleReservation | null | undefined,
  physicalRoom?: LifecyclePhysicalRoom | null
): boolean {
  if (!assignment || !reservation) return false;
  if (assignment.status !== "ASSIGNED") return false;
  if (!RELEASABLE_RESERVATION_STATUSES.has(reservation.status)) return false;
  if (physicalRoom?.status === "OCCUPIED") return false;
  return true;
}

/**
 * Filters candidate physical rooms for pre-check-in room reassignment.
 * Mirrors backend eligibility rules (same property, same room type, active,
 * not OUT_OF_SERVICE, not OCCUPIED, not the original room).
 * Client-side filtering is guidance only; backend remains authoritative.
 */
export function getEligibleReplacementRooms<T extends LifecyclePhysicalRoom>(
  physicalRooms: T[],
  reservation: LifecycleReservation | null | undefined,
  reservationRoom: LifecycleReservationRoom | null | undefined,
  currentRoomId: string
): T[] {
  if (!reservation || !reservationRoom) return [];
  return physicalRooms.filter((room) => {
    if (room.id === currentRoomId) return false;
    if (reservation.propertyId && room.propertyId && room.propertyId !== reservation.propertyId) {
      return false;
    }
    if (reservationRoom.roomTypeId && room.roomTypeId && room.roomTypeId !== reservationRoom.roomTypeId) {
      return false;
    }
    if (room.active === false) return false;
    if (room.status === "OUT_OF_SERVICE" || room.status === "OCCUPIED") return false;
    return true;
  });
}
