package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;

import java.util.List;
import java.util.UUID;

public interface AdvanceReceiptService {

    AdvanceReceiptResponse recordAdvanceReceipt(UUID folioId, String idempotencyKey, AdvanceReceiptCreateRequest request);

    IdempotentResult<AdvanceReceiptResponse> recordAdvanceReceiptIdempotent(UUID folioId, String idempotencyKey, AdvanceReceiptCreateRequest request);

    List<AdvanceReceiptResponse> getAdvanceReceiptsForFolio(UUID folioId);
}
