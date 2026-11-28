package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.request.FolioLineCreateRequest;
import com.homestay.pms_backend.dto.response.FolioLineResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;

import java.util.UUID;

public interface FolioService {

    /**
     * Creates or returns the primary operational folio for a confirmed reservation.
     * Idempotent: repeated calls return the existing folio.
     */
    FolioResponse getOrCreateFolioForReservation(UUID reservationId);

    /**
     * Retrieves an existing folio for a reservation without implicit creation.
     */
    FolioResponse getFolioByReservationId(UUID reservationId);

    /**
     * Retrieves folio details by folio ID.
     */
    FolioResponse getFolioById(UUID folioId);

    /**
     * Adds a draft or scheduled charge line item to an open folio.
     */
    FolioLineResponse addFolioLine(UUID folioId, FolioLineCreateRequest request);

    /**
     * Cancels an existing unposted draft or scheduled folio line item.
     */
    FolioLineResponse cancelFolioLine(UUID folioId, UUID lineId, String reason);
}
