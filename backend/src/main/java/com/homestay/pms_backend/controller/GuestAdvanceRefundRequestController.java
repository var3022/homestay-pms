package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.security.authorization.StaffRole;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Durable advance-refund REQUEST ONLY. A request is not approval, a journal,
 * a payment instruction, nor evidence that money left the business.
 * There is intentionally no AR-credit request, review or payout POST here.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance/refund-requests")
public class GuestAdvanceRefundRequestController {
    private final StaffAuthorizationService authorization;
    private final PropertyRepository properties;
    private final JdbcTemplate jdbc;

    public GuestAdvanceRefundRequestController(StaffAuthorizationService authorization,
                                                PropertyRepository properties,
                                                JdbcTemplate jdbc) {
        this.authorization = authorization;
        this.properties = properties;
        this.jdbc = jdbc;
    }

    public record AdvanceRequest(UUID folioId, UUID originalAdvanceReceiptId,
                                 BigDecimal amount, String reason, String evidenceReference) {}

    @PostMapping("/advance")
    @Transactional
    public ResponseEntity<Map<String, String>> submit(
            @PathVariable UUID propertyId,
            @RequestHeader(value = "Idempotency-Key", required = false) String key,
            @RequestBody AdvanceRequest request) {
        AuthenticatedStaffPrincipal principal = authorization.getCurrentPrincipal()
                .orElseThrow(() -> new AccessDeniedException("Authenticated staff session is required"));
        if (propertyId == null || !properties.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found");
        }
        if (!authorization.isAssignedToProperty(propertyId)
                || !authorization.hasPropertyRole(propertyId, StaffRole.SUPER_ADMIN,
                        StaffRole.PROPERTY_ADMIN, StaffRole.RECEPTIONIST)) {
            throw new AccessDeniedException("Refund request permission denied");
        }
        if (key == null || key.length() < 8 || key.length() > 128 || key.isBlank()) {
            throw new BusinessValidationException("Valid Idempotency-Key (8 to 128 chars) required");
        }
        if (request == null || request.folioId() == null || request.originalAdvanceReceiptId() == null
                || request.amount() == null || request.amount().signum() <= 0
                || request.amount().scale() > 2
                || request.reason() == null || request.reason().isBlank()
                || request.reason().length() > 500
                || request.evidenceReference() == null || request.evidenceReference().isBlank()
                || request.evidenceReference().length() > 255) {
            throw new BusinessValidationException("A source-linked exact INR amount, reason, and evidence are required");
        }
        UUID id = jdbc.queryForObject("""
                SELECT fn_v45_submit_advance_refund_request(?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.class,
                propertyId, request.folioId(), request.originalAdvanceReceiptId(),
                request.amount(), request.reason(), request.evidenceReference(),
                key, principal.staffUserId());
        if (id == null) {
            throw new IllegalStateException("Refund request was not persisted");
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "requestId", id.toString(),
                "status", "PENDING_REVIEW",
                "notice", "Request recorded only; no payout or accounting reversal was made"));
    }
}
