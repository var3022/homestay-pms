package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.enums.SupplierPaymentMethod;
import com.homestay.pms_backend.enums.SupplierPaymentStatus;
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
public class SupplierBillPaymentResponse {

    private UUID id;
    private UUID propertyId;
    private UUID operatingExpenseId;
    private String expenseNumber;
    private UUID vendorId;
    private String vendorName;
    private String paymentNumber;
    private SupplierPaymentMethod paymentMethod;
    private BigDecimal amount;
    private String currency;
    private LocalDate paymentDate;
    private LocalDate accountingDate;
    private SupplierPaymentStatus status;
    private PaymentVerificationMode verificationMode;
    private String externalReference;
    private Instant verifiedAt;
    private String verifiedBy;
    private String verificationNotes;
    private UUID debitAccountId;
    private String debitAccountCode;
    private UUID creditAccountId;
    private String creditAccountCode;
    private UUID journalEntryId;
    private String journalEntryNumber;
    private String idempotencyKey;
    private Instant postedAt;
    private Instant createdAt;
    private String createdBy;
}
