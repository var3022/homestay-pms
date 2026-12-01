package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FinanceVendorCreateRequest;
import com.homestay.pms_backend.dto.request.OperatingExpenseCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceVendorResponse;
import com.homestay.pms_backend.dto.response.OperatingExpenseResponse;

import java.util.List;
import java.util.UUID;

public interface OperatingExpenseService {

    FinanceVendorResponse registerVendor(UUID propertyId, FinanceVendorCreateRequest request);

    List<FinanceVendorResponse> getVendorsForProperty(UUID propertyId);

    OperatingExpenseResponse recordExpense(
            UUID propertyId,
            String idempotencyKey,
            OperatingExpenseCreateRequest request
    );

    IdempotentResult<OperatingExpenseResponse> recordExpenseIdempotent(
            UUID propertyId,
            String idempotencyKey,
            OperatingExpenseCreateRequest request
    );

    List<OperatingExpenseResponse> getExpensesForProperty(UUID propertyId, UUID vendorId);
}
