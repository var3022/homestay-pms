package com.homestay.pms_backend.service;

import com.homestay.pms_backend.security.authorization.StaffRole;

/**
 * Non-executable role design for refund approval review.
 * Final HTTP authorization must use the project's central StaffOperation policy,
 * property assignments and authenticated actor IDs; this alone never grants access.
 */
public final class GuestRefundRolePolicy {
    public enum Action { REQUEST, REVIEW, DISBURSE }

    private GuestRefundRolePolicy() {}

    public static boolean permits(Action action, StaffRole role) {
        if (action == null || role == null) return false;
        return switch (action) {
            case REQUEST -> role == StaffRole.SUPER_ADMIN
                    || role == StaffRole.PROPERTY_ADMIN || role == StaffRole.RECEPTIONIST;
            case REVIEW, DISBURSE -> role == StaffRole.SUPER_ADMIN
                    || role == StaffRole.PROPERTY_ADMIN;
        };
    }
}
