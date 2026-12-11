package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.security.authorization.FinanceReportingAuthorizationGuard;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Property-scoped refund evidence only. No POST/PATCH/DELETE handlers:
 * this endpoint cannot request, approve, reverse or disburse money.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/finance/refund-requests")
public class GuestRefundReadController {
    private final FinanceReportingAuthorizationGuard authorizationGuard;
    private final JdbcTemplate jdbcTemplate;

    public GuestRefundReadController(
            FinanceReportingAuthorizationGuard authorizationGuard,
            JdbcTemplate jdbcTemplate) {
        this.authorizationGuard = authorizationGuard;
        this.jdbcTemplate = jdbcTemplate;
    }

    public record RefundEvidence(
            UUID requestId,
            UUID folioId,
            UUID originalPaymentId,
            String sourceType,
            BigDecimal amount,
            String currency,
            String requestStatus,
            String reason,
            String evidenceReference,
            OffsetDateTime requestedAt,
            String reviewDecision,
            OffsetDateTime reviewedAt,
            UUID disbursementId,
            UUID registeredBankAccountId,
            String disbursementMethod,
            UUID journalEntryId,
            OffsetDateTime verifiedAt) {}

    @GetMapping
    public ResponseEntity<List<RefundEvidence>> getRefundRequests(
            @PathVariable UUID propertyId) {
        authorizationGuard.requireFinanceReportRead(propertyId);
        List<RefundEvidence> rows = jdbcTemplate.query("""
                SELECT r.id, r.folio_id,
                       COALESCE(r.original_advance_receipt_id, r.original_ar_collection_id) AS payment_id,
                       r.source_type, r.amount, r.currency, r.status, r.reason,
                       r.evidence_reference, r.requested_at,
                       d.decision, d.decided_at,
                       p.id AS disbursement_id, b.bank_account_id AS registered_bank_account_id,
                       p.payment_method AS disbursement_method,
                       p.journal_entry_id, p.verified_at
                FROM guest_refund_requests r
                LEFT JOIN guest_refund_review_decisions d
                  ON d.property_id = r.property_id AND d.request_id = r.id
                LEFT JOIN guest_advance_refund_disbursements p
                  ON p.property_id = r.property_id AND p.request_id = r.id
                LEFT JOIN guest_advance_refund_bank_evidence b
                  ON b.property_id = p.property_id AND b.disbursement_id = p.id
                WHERE r.property_id = ?
                ORDER BY r.requested_at DESC, r.id DESC
                LIMIT 100
                """,
                (rs, row) -> new RefundEvidence(
                        rs.getObject("id", UUID.class),
                        rs.getObject("folio_id", UUID.class),
                        rs.getObject("payment_id", UUID.class),
                        rs.getString("source_type"),
                        rs.getBigDecimal("amount"),
                        rs.getString("currency"),
                        rs.getString("status"),
                        rs.getString("reason"),
                        rs.getString("evidence_reference"),
                        rs.getObject("requested_at", OffsetDateTime.class),
                        rs.getString("decision"),
                        rs.getObject("decided_at", OffsetDateTime.class),
                        rs.getObject("disbursement_id", UUID.class),
                        rs.getObject("registered_bank_account_id", UUID.class),
                        rs.getString("disbursement_method"),
                        rs.getObject("journal_entry_id", UUID.class),
                        rs.getObject("verified_at", OffsetDateTime.class)),
                propertyId);
        return ResponseEntity.ok(rows);
    }
}
