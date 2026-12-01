package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.SupplierBillPaymentCreateRequest;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentResponse;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentSummaryResponse;

import java.util.List;
import java.util.UUID;

public interface SupplierBillPaymentService {

    SupplierBillPaymentResponse recordPayment(
            UUID propertyId,
            UUID expenseId,
            String idempotencyKey,
            SupplierBillPaymentCreateRequest request
    );

    IdempotentResult<SupplierBillPaymentResponse> recordPaymentIdempotent(
            UUID propertyId,
            UUID expenseId,
            String idempotencyKey,
            SupplierBillPaymentCreateRequest request
    );

    List<SupplierBillPaymentResponse> getPaymentsForBill(UUID propertyId, UUID expenseId);

    SupplierBillPaymentSummaryResponse getPaymentSummaryForBill(UUID propertyId, UUID expenseId);
}
