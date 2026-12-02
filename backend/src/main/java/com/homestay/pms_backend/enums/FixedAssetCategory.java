package com.homestay.pms_backend.enums;

public enum FixedAssetCategory {
    FURNITURE_AND_FIXTURES("1510"),
    BEDS_AND_MATTRESSES("1510"),
    AIR_CONDITIONERS("1520"),
    WASHING_MACHINES("1520"),
    REFRIGERATORS("1520"),
    KITCHEN_EQUIPMENT("1520"),
    COMPUTERS_AND_IT("1530"),
    OTHER_EQUIPMENT("1520");

    private final String accountCode;

    FixedAssetCategory(String accountCode) {
        this.accountCode = accountCode;
    }

    public String getAccountCode() {
        return accountCode;
    }
}
