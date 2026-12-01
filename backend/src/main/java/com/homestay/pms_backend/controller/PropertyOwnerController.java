package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.PropertyOwnerCreateRequest;
import com.homestay.pms_backend.dto.response.PropertyOwnerResponse;
import com.homestay.pms_backend.security.authorization.OwnerCapitalAuthorizationGuard;
import com.homestay.pms_backend.service.OwnerCapitalService;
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
@RequestMapping("/api/v1/properties/{propertyId}/owners")
public class PropertyOwnerController {

    private final OwnerCapitalService ownerCapitalService;
    private final OwnerCapitalAuthorizationGuard authorizationGuard;

    @Autowired
    public PropertyOwnerController(
            OwnerCapitalService ownerCapitalService,
            OwnerCapitalAuthorizationGuard authorizationGuard
    ) {
        this.ownerCapitalService = ownerCapitalService;
        this.authorizationGuard = authorizationGuard;
    }

    @PostMapping
    public ResponseEntity<PropertyOwnerResponse> registerOwner(
            @PathVariable UUID propertyId,
            @RequestBody PropertyOwnerCreateRequest request
    ) {
        authorizationGuard.requireOwnerCapitalManage(propertyId);
        PropertyOwnerResponse response = ownerCapitalService.registerOwner(propertyId, request);
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    @GetMapping
    public ResponseEntity<List<PropertyOwnerResponse>> getOwnersForProperty(
            @PathVariable UUID propertyId
    ) {
        authorizationGuard.requireOwnerCapitalRead(propertyId);
        return ResponseEntity.ok(ownerCapitalService.getOwnersForProperty(propertyId));
    }
}
