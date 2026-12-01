package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.DerivedBillPaymentStatus;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class SupplierBillPaymentSummaryResponse {

    private UUID propertyId;
    private UUID operatingExpenseId;
    private String expenseNumber;
    private UUID vendorId;
    private String vendorName;
    private String currency;
    private BigDecimal originalBillAmount;
    private BigDecimal totalPostedPayments;
    private BigDecimal outstandingPayable;
    private DerivedBillPaymentStatus derivedPaymentStatus;
    private int paymentCount;
}
