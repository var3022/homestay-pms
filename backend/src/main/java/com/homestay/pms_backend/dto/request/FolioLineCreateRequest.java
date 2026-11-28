package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.FolioLineStatus;
import com.homestay.pms_backend.enums.FolioLineType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FolioLineCreateRequest {

    private UUID reservationRoomId;

    @NotNull(message = "Line type is required")
    private FolioLineType lineType;

    private FolioLineStatus status = FolioLineStatus.DRAFT;

    @NotNull(message = "Charge date is required")
    private LocalDate chargeDate;

    @NotBlank(message = "Description is required")
    @Size(max = 255, message = "Description must not exceed 255 characters")
    private String description;

    @NotNull(message = "Unit price is required")
    @DecimalMin(value = "0.00", message = "Unit price must be non-negative")
    private BigDecimal unitPrice;

    @Min(value = 1, message = "Quantity must be at least 1")
    private int quantity = 1;
}
