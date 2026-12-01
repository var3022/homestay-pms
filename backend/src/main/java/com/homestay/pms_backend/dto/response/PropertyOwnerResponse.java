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
public class PropertyOwnerResponse {

    private UUID id;
    private UUID propertyId;
    private String ownerName;
    private String contactEmail;
    private String contactPhone;
    private boolean active;
    private BigDecimal totalCapitalContributed;
    private Instant createdAt;
    private String createdBy;
    private Instant updatedAt;
    private String updatedBy;
}
