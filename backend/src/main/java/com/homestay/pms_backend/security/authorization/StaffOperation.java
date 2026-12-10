package com.homestay.pms_backend.security.authorization;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * PMS Domain Operations and their explicit Staff Role allowlists.
 *
 * Implements a centralized least-privilege operation-to-role policy:
 * - VIEWER has strictly read-only visibility and is denied all state mutations.
 * - ACCOUNTANT has financial/operational reconciliation read visibility but is denied
 *   room management, reservation mutations, and guest identity document privileges.
 * - RECEPTIONIST has front-desk operational authority but is denied property/room administrative configuration.
 * - PROPERTY_ADMIN has administrative authority scoped strictly to assigned properties.
 * - SUPER_ADMIN has global authority across all properties.
 */
public enum StaffOperation {

    /**
     * Read property metadata, settings, and general configurations.
     */
    PROPERTY_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST,
            StaffRole.ACCOUNTANT,
            StaffRole.VIEWER
    )),

    /**
     * Administrative modification of property settings, policies, and operational details.
     */
    PROPERTY_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    )),

    /**
     * Read room details, types, beds, and availability.
     */
    ROOM_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST,
            StaffRole.ACCOUNTANT,
            StaffRole.VIEWER
    )),

    /**
     * Administrative configuration of rooms, room types, and bed layouts.
     */
    ROOM_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    )),

    /**
     * Operational update of housekeeping and maintenance room statuses.
     */
    ROOM_STATUS_UPDATE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Read full reservation details, financial pricing, nightly rates, subtotals, external booking IDs,
     * and special requests across reservations and reservation rooms.
     *
     * Authorized roles:
     * - SUPER_ADMIN (global authority)
     * - PROPERTY_ADMIN (property-scoped administrative authority)
     * - RECEPTIONIST (property-scoped front desk operational authority)
     * - ACCOUNTANT (property-scoped financial and operational reconciliation)
     *
     * Privacy & Security Constraints:
     * - VIEWER is strictly excluded from full reservation and reservation-room reads because complete
     *   responses expose sensitive guest and financial details (nightly rates, subtotals, booking references,
     *   special requests).
     * - Sanitized booking-calendar summary responses for VIEWER can be introduced in a future step
     *   with a distinct operation and restricted DTO.
     */
    RESERVATION_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST,
            StaffRole.ACCOUNTANT
    )),

    /**
     * Create, modify, confirm, or cancel guest reservations.
     */
    RESERVATION_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Read full guest profiles including sensitive PII (names, phone numbers, email addresses,
     * and identity document numbers).
     *
     * Restricted to operational roles requiring identity verification during check-in/management:
     * SUPER_ADMIN, PROPERTY_ADMIN, and RECEPTIONIST.
     *
     * Privacy & Security Constraints:
     * - VIEWER and ACCOUNTANT are strictly excluded from full guest-profile reads.
     * - Sanitized guest summaries can be introduced in a future hardening step with a distinct
     *   operation and restricted DTO.
     */
    GUEST_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Create and update guest profiles.
     */
    GUEST_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Read operational guest folio details, draft charges, and estimated balances.
     * Authorized for front desk operations and accounting audit reconciliation.
     * VIEWER is strictly excluded to protect guest financial details.
     */
    FOLIO_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST,
            StaffRole.ACCOUNTANT
    )),

    /**
     * Provision operational folios and add/cancel draft or scheduled charges.
     * Restricted to operational front desk and administrative roles.
     */
    FOLIO_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Record verified guest advance receipts (cash, UPI, bank transfer).
     * Restricted to operational front desk and administrative roles.
     * ACCOUNTANT and VIEWER are excluded from creating advance receipts.
     */
    PAYMENT_RECORD(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Post earned accommodation charges (night audit / room-night posting).
     * Restricted to operational front desk and administrative roles.
     * ACCOUNTANT and VIEWER are excluded from posting earned charges.
     */
    EARNED_CHARGE_POST(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Post guest advance deposit applications against earned room receivables.
     * Restricted to operational front desk and administrative roles.
     * ACCOUNTANT and VIEWER are excluded from posting deposit applications.
     */
    DEPOSIT_APPLICATION_POST(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Read property-scoped owner registry and owner capital contributions.
     * Restricted to SUPER_ADMIN, PROPERTY_ADMIN, and ACCOUNTANT.
     * RECEPTIONIST and VIEWER are strictly excluded.
     */
    OWNER_CAPITAL_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.ACCOUNTANT
    )),

    /**
     * Register property owners and post owner capital contributions.
     * Restricted strictly to SUPER_ADMIN and PROPERTY_ADMIN.
     * RECEPTIONIST, ACCOUNTANT, and VIEWER are strictly excluded.
     */
    OWNER_CAPITAL_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    )),

    /**
     * Read property-scoped finance vendors and operating expenses / unpaid vendor bills.
     * Restricted to SUPER_ADMIN, PROPERTY_ADMIN, and ACCOUNTANT.
     * RECEPTIONIST and VIEWER are strictly excluded.
     */
    OPERATING_EXPENSE_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.ACCOUNTANT
    )),

    /**
     * Register finance vendors and record paid operating expenses or unpaid vendor bills.
     * Restricted strictly to SUPER_ADMIN and PROPERTY_ADMIN.
     * RECEPTIONIST, ACCOUNTANT, and VIEWER are strictly excluded.
     */
    OPERATING_EXPENSE_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    )),

    /**
     * Read supplier bill payments and derived bill payment summaries.
     * Restricted to SUPER_ADMIN, PROPERTY_ADMIN, and ACCOUNTANT.
     * RECEPTIONIST and VIEWER are strictly excluded.
     */
    SUPPLIER_PAYMENT_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.ACCOUNTANT
    )),

    /**
     * Record supplier payments against unpaid vendor bills.
     * Restricted strictly to SUPER_ADMIN and PROPERTY_ADMIN.
     * RECEPTIONIST, ACCOUNTANT, and VIEWER are strictly excluded.
     */
    SUPPLIER_PAYMENT_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    )),

    /**
     * Read property fixed-asset policies and fixed-asset register entries.
     * Restricted to SUPER_ADMIN, PROPERTY_ADMIN, and ACCOUNTANT.
     */
    FIXED_ASSET_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.ACCOUNTANT
    )),

    /**
     * Approve property asset policies, register fixed-asset acquisitions, and update asset operational location.
     * Restricted strictly to SUPER_ADMIN and PROPERTY_ADMIN.
     */
    FIXED_ASSET_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    )),

    /**
     * Read property-scoped finance dashboard metrics, GL aggregates, and reconciliation indicators.
     * Restricted strictly to SUPER_ADMIN, PROPERTY_ADMIN, and ACCOUNTANT.
     * RECEPTIONIST and VIEWER are strictly excluded.
     */
    FINANCE_REPORT_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.ACCOUNTANT
    )),

    /**
     * Read property-scoped bank account metadata and reconciliation history.
     * Restricted strictly to SUPER_ADMIN, PROPERTY_ADMIN, and ACCOUNTANT.
     */
    FINANCE_RECONCILIATION_READ(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.ACCOUNTANT
    )),

    /**
     * Register or activate/deactivate property-scoped physical bank accounts and manage reconciliation drafts.
     * Restricted strictly to SUPER_ADMIN and PROPERTY_ADMIN.
     */
    FINANCE_RECONCILIATION_MANAGE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    )),

    /**
     * Submit a refund request for independent review.
     * This operation never authorizes disbursement or changes the ledger.
     */
    GUEST_REFUND_REQUEST(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN,
            StaffRole.RECEPTIONIST
    )),

    /**
     * Approve or reject a source-linked guest refund request.
     * A separate actor from the requester must approve.
     */
    GUEST_REFUND_APPROVE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    )),

    /**
     * Release an independently approved refund for a verified payout.
     * Separate actor checks and payment-provider safety remain mandatory.
     */
    GUEST_REFUND_DISBURSE(Set.of(
            StaffRole.SUPER_ADMIN,
            StaffRole.PROPERTY_ADMIN
    ));

    private final Set<StaffRole> authorizedRoles;

    StaffOperation(Set<StaffRole> authorizedRoles) {
        this.authorizedRoles = Collections.unmodifiableSet(EnumSet.copyOf(authorizedRoles));
    }

    /**
     * Returns the unmodifiable set of StaffRoles authorized for this operation.
     */
    public Set<StaffRole> getAuthorizedRoles() {
        return authorizedRoles;
    }

    /**
     * Determines whether the given role is authorized to perform this operation.
     *
     * @param role the staff role to check
     * @return true if authorized, false otherwise
     */
    public boolean isAuthorized(StaffRole role) {
        return role != null && authorizedRoles.contains(role);
    }
}
