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
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import java.util.UUID;

/**
 * Independent review EVIDENCE ONLY. APPROVED does not initiate payment,
 * journal reversal, settlement, bank transfer, or guest money movement.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance/refund-requests")
public class GuestAdvanceRefundReviewController {
    private final StaffAuthorizationService authorization;
    private final PropertyRepository properties;
    private final JdbcTemplate jdbc;

    public GuestAdvanceRefundReviewController(StaffAuthorizationService authorization,
                                               PropertyRepository properties,
                                               JdbcTemplate jdbc) {
        this.authorization = authorization;
        this.properties = properties;
        this.jdbc = jdbc;
    }

    public record ReviewRequest(String decision, String reason, String evidenceReference) {}

    @PostMapping("/{requestId}/review")
    @Transactional
    public ResponseEntity<Map<String, String>> review(
            @PathVariable UUID propertyId,
            @PathVariable UUID requestId,
            @RequestBody ReviewRequest request) {
        AuthenticatedStaffPrincipal reviewer = authorization.getCurrentPrincipal()
                .orElseThrow(() -> new AccessDeniedException("Authenticated reviewer required"));
        if (propertyId == null || !properties.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found");
        }
        if (!authorization.isAssignedToProperty(propertyId)
                || !authorization.hasPropertyRole(propertyId,
                        StaffRole.SUPER_ADMIN, StaffRole.PROPERTY_ADMIN)) {
            throw new AccessDeniedException("Independent property administrator review required");
        }
        if (requestId == null || request == null
                || (!"APPROVED".equals(request.decision()) && !"REJECTED".equals(request.decision()))
                || request.reason() == null || request.reason().isBlank()
                || request.reason().length() > 500
                || request.evidenceReference() == null || request.evidenceReference().isBlank()
                || request.evidenceReference().length() > 255) {
            throw new BusinessValidationException("Valid review decision, reason and evidence are required");
        }

        UUID decisionId = jdbc.queryForObject("""
                SELECT fn_v46_review_advance_refund_request(?, ?, ?, ?, ?, ?)
                """, UUID.class, propertyId, requestId, request.decision(),
                request.reason(), request.evidenceReference(), reviewer.staffUserId());

        if (decisionId == null) throw new IllegalStateException("Refund decision not persisted");
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "decisionId", decisionId.toString(),
                "decision", request.decision(),
                "notice", "Review evidence saved; no refund has been paid"));
    }
}
