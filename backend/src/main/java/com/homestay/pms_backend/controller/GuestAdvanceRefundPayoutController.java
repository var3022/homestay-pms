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
 * Records an externally completed, independently verified guest advance
 * refund. NEVER transmits funds or initiates a bank/gateway payment.
 *
 * Database function validates the source receipt, approval separation,
 * open accounting period, immutable journal, reservation and payout evidence.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance/refund-requests")
public class GuestAdvanceRefundPayoutController {
    private final StaffAuthorizationService authorization;
    private final PropertyRepository properties;
    private final JdbcTemplate jdbc;

    public GuestAdvanceRefundPayoutController(
            StaffAuthorizationService authorization,
            PropertyRepository properties,
            JdbcTemplate jdbc) {
        this.authorization = authorization;
        this.properties = properties;
        this.jdbc = jdbc;
    }

    public record VerifiedPayoutRequest(UUID bankAccountId,
                                       String paymentMethod,
                                       String externalReference,
                                       String verificationNotes,
                                       Boolean cashDisbursedAcknowledged,
                                       Boolean bankDebitVerified) {}

    @PostMapping("/{requestId}/verified-payout")
    @Transactional
    public ResponseEntity<Map<String,String>> recordVerifiedPayout(
            @PathVariable UUID propertyId,
            @PathVariable UUID requestId,
            @RequestBody VerifiedPayoutRequest request) {
        AuthenticatedStaffPrincipal staff = authorization.getCurrentPrincipal()
                .orElseThrow(() -> new AccessDeniedException("Authenticated payout verifier required"));
        if (propertyId == null || !properties.existsById(propertyId)) {
            throw new ResourceNotFoundException("Property not found");
        }
        if (!authorization.isAssignedToProperty(propertyId)
                || !authorization.hasPropertyRole(propertyId,
                        StaffRole.SUPER_ADMIN, StaffRole.PROPERTY_ADMIN)) {
            throw new AccessDeniedException("Property administrator payout verification required");
        }
        if (requestId == null || request == null
                || (!"BANK_PAYMENT".equals(request.paymentMethod())
                    && !"CASH_PAYMENT".equals(request.paymentMethod()))
                || request.verificationNotes() == null || request.verificationNotes().isBlank()
                || request.verificationNotes().length() > 500
                || ("BANK_PAYMENT".equals(request.paymentMethod())
                    && (request.externalReference() == null
                        || request.externalReference().isBlank()
                        || request.externalReference().length() > 128
                        || !Boolean.TRUE.equals(request.bankDebitVerified())
                        || request.bankAccountId() == null))
                || ("CASH_PAYMENT".equals(request.paymentMethod())
                    && (!Boolean.TRUE.equals(request.cashDisbursedAcknowledged())
                        || request.bankAccountId() != null))) {
            throw new BusinessValidationException("Verified cash payout or bank debit reference/evidence is required");
        }

        UUID disbursementId = jdbc.queryForObject("""
                SELECT fn_v49_record_verified_advance_refund(?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, UUID.class, propertyId, requestId, request.bankAccountId(), request.paymentMethod(),
                request.externalReference(), request.verificationNotes(),
                Boolean.TRUE.equals(request.cashDisbursedAcknowledged()),
                Boolean.TRUE.equals(request.bankDebitVerified()),
                staff.staffUserId());
        if (disbursementId == null) throw new IllegalStateException("Payout journal could not be confirmed");
        return ResponseEntity.status(HttpStatus.CREATED).body(Map.of(
                "disbursementId", disbursementId.toString(),
                "status", "POSTED",
                "notice", "Verified external payout recorded in the ledger; no bank transfer was initiated"));
    }
}
