package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.FolioStatus;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FolioResponse {

    private UUID id;
    private String folioNumber;
    private UUID propertyId;
    private UUID reservationId;
    private UUID guestId;
    private FolioStatus status;
    private String currency;

    /**
     * Authoritative active accommodation estimate derived from reservation_rooms.subtotal.
     * Prospective booking estimate, not an account receivable or earned revenue.
     */
    private BigDecimal currentAccommodationSubtotal;

    /**
     * Sum of draft and scheduled folio line charges (e.g. incidentals or extra services).
     */
    private BigDecimal estimatedCharges;

    /**
     * Authoritative posted financial totals (enforced at 0.00 in V15).
     */
    private BigDecimal postedCharges;
    private BigDecimal postedPayments;
    private BigDecimal postedBalance;

    private List<FolioLineResponse> lines = new ArrayList<>();

    private Instant openedAt;
    private Instant closedAt;
    private Instant createdAt;
    private String createdBy;
    private Instant updatedAt;
    private String updatedBy;
}
