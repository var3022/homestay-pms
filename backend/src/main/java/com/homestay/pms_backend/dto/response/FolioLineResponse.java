package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.FolioLineStatus;
import com.homestay.pms_backend.enums.FolioLineType;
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
public class FolioLineResponse {

    private UUID id;
    private UUID folioId;
    private UUID propertyId;
    private UUID reservationRoomId;
    private int lineNumber;
    private FolioLineType lineType;
    private FolioLineStatus status;
    private LocalDate chargeDate;
    private String description;
    private BigDecimal unitPrice;
    private int quantity;
    private BigDecimal amount;
    private Instant createdAt;
    private String createdBy;
    private Instant updatedAt;
    private String updatedBy;
}
