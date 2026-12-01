package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.ExpenseSettlementStatus;
import com.homestay.pms_backend.enums.OperatingExpenseCategory;
import com.homestay.pms_backend.enums.OperatingExpenseStatus;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class OperatingExpenseResponse {

    private UUID id;
    private UUID propertyId;
    private UUID vendorId;
    private String vendorName;
    private String expenseNumber;
    private OperatingExpenseCategory expenseCategory;
    private ExpensePaymentType paymentType;
    private ExpenseSettlementStatus settlementStatus;
    private String description;
    private String vendorInvoiceNumber;
    private String evidenceReference;
    private LocalDate expenseDate;
    private LocalDate accountingDate;
    private BigDecimal amount;
    private String currency;
    private OperatingExpenseStatus status;
    private String classificationDecision;
    private String classificationRationale;
    private String classifiedBy;
    private UUID expenseAccountId;
    private String expenseAccountCode;
    private UUID creditAccountId;
    private String creditAccountCode;
    private UUID journalEntryId;
    private String journalEntryNumber;
    private String idempotencyKey;
    private Instant postedAt;
    private Instant createdAt;
    private String createdBy;
}
