package com.homestay.pms_backend.enums;

/**
 * Explicitly distinguishes how receipt verification was established.
 *
 * Front-desk cashiering operates strictly via MANUAL_STAFF_ATTESTATION (for electronic payments)
 * or PHYSICAL_CASH_ACKNOWLEDGED (for cash).
 * AUTOMATED_BANK_RECONCILIATION is reserved for future automated statement ingestion.
 */
public enum PaymentVerificationMode {
    PHYSICAL_CASH_ACKNOWLEDGED,
    MANUAL_STAFF_ATTESTATION,
    AUTOMATED_BANK_RECONCILIATION
}
