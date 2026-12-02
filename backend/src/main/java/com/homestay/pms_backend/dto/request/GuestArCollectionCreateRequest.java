package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.PaymentMethod;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
public class GuestArCollectionCreateRequest {

    @NotNull(message = "Collection amount is required")
    @DecimalMin(value = "0.01", message = "Collection amount must be strictly greater than 0.00")
    private BigDecimal amount;

    @NotNull(message = "Payment method is required")
    private PaymentMethod paymentMethod;

    @Size(max = 128, message = "External reference must not exceed 128 characters")
    private String externalReference;

    private Boolean verified;

    @Size(max = 255, message = "Verification notes must not exceed 255 characters")
    private String verificationNotes;

    private LocalDate paymentDate;
}
