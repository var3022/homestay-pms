package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.GuestArCollectionCreateRequest;
import com.homestay.pms_backend.dto.response.GuestArCollectionResponse;

import java.util.List;
import java.util.UUID;

public interface GuestArCollectionService {

    IdempotentResult<GuestArCollectionResponse> collectGuestArIdempotent(
            UUID folioId,
            String idempotencyKey,
            GuestArCollectionCreateRequest request
    );

    List<GuestArCollectionResponse> getCollectionsForFolio(UUID folioId);
}
