package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.OperatingExpenseCreateRequest;
import com.homestay.pms_backend.dto.response.OperatingExpenseResponse;
import com.homestay.pms_backend.security.authorization.OperatingExpenseAuthorizationGuard;
import com.homestay.pms_backend.service.OperatingExpenseService;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/properties/{propertyId}/expenses")
public class OperatingExpenseController {

    private final OperatingExpenseService operatingExpenseService;
    private final OperatingExpenseAuthorizationGuard authorizationGuard;

    @Autowired
    public OperatingExpenseController(
            OperatingExpenseService operatingExpenseService,
            OperatingExpenseAuthorizationGuard authorizationGuard
    ) {
        this.operatingExpenseService = operatingExpenseService;
        this.authorizationGuard = authorizationGuard;
    }

    @PostMapping
    public ResponseEntity<OperatingExpenseResponse> recordExpense(
            @PathVariable UUID propertyId,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody OperatingExpenseCreateRequest request
    ) {
        authorizationGuard.requireExpenseManage(propertyId);
        IdempotentResult<OperatingExpenseResponse> result =
                operatingExpenseService.recordExpenseIdempotent(propertyId, idempotencyKey, request);
        HttpHeaders headers = new HttpHeaders();
        headers.set("Idempotency-Key", result.idempotencyKey());
        if (result.replayed()) {
            headers.set("Idempotent-Replayed", "true");
            return new ResponseEntity<>(result.data(), headers, HttpStatus.OK);
        }
        return new ResponseEntity<>(result.data(), headers, HttpStatus.CREATED);
    }

    @GetMapping
    public ResponseEntity<List<OperatingExpenseResponse>> getExpensesForProperty(
            @PathVariable UUID propertyId,
            @RequestParam(value = "vendorId", required = false) UUID vendorId
    ) {
        authorizationGuard.requireExpenseRead(propertyId);
        return ResponseEntity.ok(operatingExpenseService.getExpensesForProperty(propertyId, vendorId));
    }
}
