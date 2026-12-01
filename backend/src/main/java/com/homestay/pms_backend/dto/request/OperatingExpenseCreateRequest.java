package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.OperatingExpenseCategory;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class OperatingExpenseCreateRequest {

    private UUID vendorId;
    private OperatingExpenseCategory expenseCategory;
    private ExpensePaymentType paymentType;
    private String description;
    private String vendorInvoiceNumber;
    private String evidenceReference;
    private LocalDate expenseDate;
    private LocalDate accountingDate;
    private BigDecimal amount;
    private String currency;
    private Boolean nonCapitalExpenseConfirmed;
    private String classificationRationale;
}
