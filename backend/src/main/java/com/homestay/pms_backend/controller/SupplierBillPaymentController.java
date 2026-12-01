package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.SupplierBillPaymentCreateRequest;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentResponse;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentSummaryResponse;
import com.homestay.pms_backend.security.authorization.OperatingExpenseAuthorizationGuard;
import com.homestay.pms_backend.service.SupplierBillPaymentService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/properties/{propertyId}/expenses/{expenseId}")
public class SupplierBillPaymentController {

    private final SupplierBillPaymentService paymentService;
    private final OperatingExpenseAuthorizationGuard authorizationGuard;

    @Autowired
    public SupplierBillPaymentController(
            SupplierBillPaymentService paymentService,
            OperatingExpenseAuthorizationGuard authorizationGuard
    ) {
        this.paymentService = paymentService;
        this.authorizationGuard = authorizationGuard;
    }

    @PostMapping("/payments")
    public ResponseEntity<SupplierBillPaymentResponse> recordPayment(
            @PathVariable UUID propertyId,
            @PathVariable UUID expenseId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody SupplierBillPaymentCreateRequest request
    ) {
        authorizationGuard.requireSupplierPaymentManage(propertyId);
        IdempotentResult<SupplierBillPaymentResponse> result =
                paymentService.recordPaymentIdempotent(propertyId, expenseId, idempotencyKey, request);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", result.idempotencyKey());
        if (result.replayed()) {
            headers.set("Idempotent-Replayed", "true");
            return new ResponseEntity<>(result.data(), headers, HttpStatus.OK);
        }
        return new ResponseEntity<>(result.data(), headers, HttpStatus.CREATED);
    }

    @GetMapping("/payments")
    public ResponseEntity<List<SupplierBillPaymentResponse>> getPaymentsForBill(
            @PathVariable UUID propertyId,
            @PathVariable UUID expenseId
    ) {
        authorizationGuard.requireSupplierPaymentRead(propertyId);
        return ResponseEntity.ok(paymentService.getPaymentsForBill(propertyId, expenseId));
    }

    @GetMapping("/payment-summary")
    public ResponseEntity<SupplierBillPaymentSummaryResponse> getPaymentSummaryForBill(
            @PathVariable UUID propertyId,
            @PathVariable UUID expenseId
    ) {
        authorizationGuard.requireSupplierPaymentRead(propertyId);
        return ResponseEntity.ok(paymentService.getPaymentSummaryForBill(propertyId, expenseId));
    }
}
