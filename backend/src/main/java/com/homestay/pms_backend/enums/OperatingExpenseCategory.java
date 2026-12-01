package com.homestay.pms_backend.enums;

public enum OperatingExpenseCategory {
    RENT_LEASE("5050"),
    UTILITIES("5100"),
    SALARIES_WAGES("5150"),
    CLEANING_SUPPLIES("5010"),
    GUEST_AMENITIES("5020"),
    MAINTENANCE_REPAIRS("5200"),
    MARKETING_ADVERTISING("5350"),
    LAUNDRY_HOUSEKEEPING("5250"),
    OTA_PAYMENT_COMMISSIONS("5300"),
    GENERAL_OPERATING_SUPPLIES("5000");

    private final String accountCode;

    OperatingExpenseCategory(String accountCode) {
        this.accountCode = accountCode;
    }

    public String getAccountCode() {
        return accountCode;
    }
}
