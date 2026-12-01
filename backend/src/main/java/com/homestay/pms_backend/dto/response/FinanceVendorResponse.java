package com.homestay.pms_backend.dto.response;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FinanceVendorResponse {

    private UUID id;
    private UUID propertyId;
    private String vendorName;
    private String contactEmail;
    private String contactPhone;
    private boolean active;
    private BigDecimal totalExpensesRecognized;
    private BigDecimal totalUnpaidBalance;
    private Instant createdAt;
    private String createdBy;
    private Instant updatedAt;
    private String updatedBy;
}
