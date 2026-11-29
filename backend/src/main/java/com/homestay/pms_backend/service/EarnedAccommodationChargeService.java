package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.EarnedChargePostRequest;
import com.homestay.pms_backend.dto.response.EarnedAccommodationChargeResponse;

import java.util.List;
import java.util.UUID;

public interface EarnedAccommodationChargeService {

    List<EarnedAccommodationChargeResponse> postEarnedAccommodationCharges(
            UUID folioId, String idempotencyKey, EarnedChargePostRequest request
    );

    IdempotentResult<List<EarnedAccommodationChargeResponse>> postEarnedAccommodationChargesIdempotent(
            UUID folioId, String idempotencyKey, EarnedChargePostRequest request
    );

    List<EarnedAccommodationChargeResponse> getEarnedChargesForFolio(UUID folioId);

    com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse getFolioFinancialSummary(UUID folioId);
}
