package com.homestay.pms_backend.enums;

public enum IdempotencyOperation {
    CREATE_GUEST,
    CREATE_RESERVATION,
    RECORD_ADVANCE_RECEIPT,
    POST_EARNED_ROOM_CHARGE,
    APPLY_ADVANCE_DEPOSIT
}
