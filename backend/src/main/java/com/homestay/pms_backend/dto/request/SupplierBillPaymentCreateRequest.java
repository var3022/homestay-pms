package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.SupplierPaymentMethod;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
public class SupplierBillPaymentCreateRequest {

    private SupplierPaymentMethod paymentMethod;
    private BigDecimal amount;
    private String currency;
    private LocalDate paymentDate;
    private LocalDate accountingDate;
    private String externalReference;
    private Boolean cashDisbursementAcknowledged;
    private Boolean bankDebitVerified;
    private String verificationNotes;
}
