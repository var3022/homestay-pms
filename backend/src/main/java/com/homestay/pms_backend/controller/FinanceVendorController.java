package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.FinanceVendorCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceVendorResponse;
import com.homestay.pms_backend.security.authorization.OperatingExpenseAuthorizationGuard;
import com.homestay.pms_backend.service.OperatingExpenseService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/properties/{propertyId}/vendors")
public class FinanceVendorController {

    private final OperatingExpenseService operatingExpenseService;
    private final OperatingExpenseAuthorizationGuard authorizationGuard;

    @Autowired
    public FinanceVendorController(
            OperatingExpenseService operatingExpenseService,
            OperatingExpenseAuthorizationGuard authorizationGuard
    ) {
        this.operatingExpenseService = operatingExpenseService;
        this.authorizationGuard = authorizationGuard;
    }

    @PostMapping
    public ResponseEntity<FinanceVendorResponse> registerVendor(
            @PathVariable UUID propertyId,
            @RequestBody FinanceVendorCreateRequest request
    ) {
        authorizationGuard.requireExpenseManage(propertyId);
        FinanceVendorResponse response = operatingExpenseService.registerVendor(propertyId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<FinanceVendorResponse>> getVendorsForProperty(
            @PathVariable UUID propertyId
    ) {
        authorizationGuard.requireExpenseRead(propertyId);
        return ResponseEntity.ok(operatingExpenseService.getVendorsForProperty(propertyId));
    }
}
