package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.DepositApplicationRequest;
import com.homestay.pms_backend.dto.response.DepositApplicationResponse;

import java.util.List;
import java.util.UUID;

public interface DepositApplicationService {

    DepositApplicationResponse applyDeposit(UUID folioId, String idempotencyKey, DepositApplicationRequest request);

    IdempotentResult<DepositApplicationResponse> applyDepositIdempotent(UUID folioId, String idempotencyKey, DepositApplicationRequest request);

    List<DepositApplicationResponse> getDepositApplicationsForFolio(UUID folioId);

    List<DepositApplicationResponse> getDepositApplicationsForReceipt(UUID receiptId);
}
