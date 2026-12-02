package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.request.GuestCreateRequest;
import com.homestay.pms_backend.dto.request.ReservationCreateRequest;
import com.homestay.pms_backend.dto.request.ReservationRoomCreateRequest;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class IdempotencyFingerprintService {

    public String generateGuestFingerprint(GuestCreateRequest request) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(request.getPropertyId()));
        appendField(sb, "name", normalizeString(request.getName()));
        appendField(sb, "phone", normalizeString(request.getPhone()));
        appendField(sb, "email", normalizeEmail(request.getEmail()));
        appendField(sb, "address", normalizeString(request.getAddress()));
        appendField(sb, "city", normalizeString(request.getCity()));
        appendField(sb, "state", normalizeString(request.getState()));
        appendField(sb, "country", normalizeString(request.getCountry()));
        appendField(sb, "postalCode", normalizeString(request.getPostalCode()));
        appendField(sb, "idType", normalizeEnum(request.getIdType()));
        appendField(sb, "idNumber", normalizeString(request.getIdNumber()));
        appendField(sb, "idDocumentImageKey", normalizeString(request.getIdDocumentImageKey()));

        return sha256Hex(sb.toString());
    }

    public String generateReservationFingerprint(ReservationCreateRequest request) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(request.getPropertyId()));
        appendField(sb, "primaryGuestId", normalizeUuid(request.getPrimaryGuestId()));
        appendField(sb, "checkInDate", normalizeDate(request.getCheckInDate()));
        appendField(sb, "checkOutDate", normalizeDate(request.getCheckOutDate()));
        appendField(sb, "adults", normalizeInt(request.getAdults()));
        appendField(sb, "children", normalizeInt(request.getChildren()));
        appendField(sb, "infants", normalizeInt(request.getInfants()));
        appendField(sb, "bookingSourceId", normalizeUuid(request.getBookingSourceId()));
        appendField(sb, "externalBookingId", normalizeString(request.getExternalBookingId()));
        appendField(sb, "specialRequests", normalizeString(request.getSpecialRequests()));

        sb.append("rooms:");
        if (request.getReservationRooms() == null) {
            sb.append("-1;");
        } else {
            List<ReservationRoomCreateRequest> sorted = request.getReservationRooms().stream()
                    .sorted(Comparator.comparing(
                            (ReservationRoomCreateRequest r) -> r.getRoomTypeId() != null ? r.getRoomTypeId().toString() : ""
                    ).thenComparingInt(ReservationRoomCreateRequest::getQuantity)
                     .thenComparing((ReservationRoomCreateRequest r) -> normalizeDecimal(r.getUnitPrice()),
                             Comparator.nullsFirst(String::compareTo)))
                    .toList();

            StringBuilder roomsSb = new StringBuilder();
            for (ReservationRoomCreateRequest room : sorted) {
                roomsSb.append("[");
                appendField(roomsSb, "roomTypeId", normalizeUuid(room.getRoomTypeId()));
                appendField(roomsSb, "quantity", normalizeInt(room.getQuantity()));
                appendField(roomsSb, "unitPrice", normalizeDecimal(room.getUnitPrice()));
                roomsSb.append("]");
            }
            String roomsStr = roomsSb.toString();
            sb.append(roomsStr.length()).append(":").append(roomsStr).append(";");
        }

        return sha256Hex(sb.toString());
    }

    public String generateAdvanceReceiptFingerprint(UUID folioId, com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest request) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "folioId", normalizeUuid(folioId));
        appendField(sb, "amount", normalizeDecimal(request.getAmount()));
        appendField(sb, "paymentMethod", normalizeEnum(request.getPaymentMethod()));
        appendField(sb, "externalReference", normalizeString(request.getExternalReference()));
        appendField(sb, "verificationNotes", normalizeString(request.getVerificationNotes()));
        appendField(sb, "paymentDate", normalizeDate(request.getPaymentDate()));
        return sha256Hex(sb.toString());
    }

    public String generateGuestArCollectionFingerprint(UUID folioId, com.homestay.pms_backend.dto.request.GuestArCollectionCreateRequest request) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "folioId", normalizeUuid(folioId));
        appendField(sb, "amount", normalizeDecimal(request.getAmount()));
        appendField(sb, "paymentMethod", normalizeEnum(request.getPaymentMethod()));
        appendField(sb, "externalReference", normalizeString(request.getExternalReference()));
        appendField(sb, "verificationNotes", normalizeString(request.getVerificationNotes()));
        appendField(sb, "paymentDate", normalizeDate(request.getPaymentDate()));
        appendField(sb, "verified", request.getVerified() != null ? request.getVerified().toString() : "null");
        return sha256Hex(sb.toString());
    }

    public String generateEarnedChargePostFingerprint(UUID folioId, com.homestay.pms_backend.dto.request.EarnedChargePostRequest request) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "folioId", normalizeUuid(folioId));
        if (request != null && request.getServiceDate() != null) {
            appendField(sb, "serviceDate", normalizeDate(request.getServiceDate()));
        } else {
            appendField(sb, "serviceDate", "ALL_ELIGIBLE");
        }
        return sha256Hex(sb.toString());
    }

    public String generateDepositApplicationFingerprint(UUID folioId, com.homestay.pms_backend.dto.request.DepositApplicationRequest request) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "folioId", normalizeUuid(folioId));
        if (request != null) {
            appendField(sb, "advanceReceiptId", normalizeUuid(request.getAdvanceReceiptId()));
            appendField(sb, "amount", normalizeDecimal(request.getAmount()));
        }
        return sha256Hex(sb.toString());
    }

    public String generateOwnerCapitalFingerprint(
            UUID propertyId,
            com.homestay.pms_backend.dto.request.OwnerCapitalContributionRequest request
    ) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(propertyId));
        if (request != null) {
            appendField(sb, "ownerId", normalizeUuid(request.getOwnerId()));
            appendField(sb, "contributionMethod", normalizeEnum(request.getContributionMethod()));
            appendField(sb, "amount", normalizeDecimal(request.getAmount()));
            appendField(sb, "currency", normalizeString(request.getCurrency()));
            appendField(sb, "transactionDate", normalizeDate(request.getTransactionDate()));
            appendField(sb, "accountingDate", normalizeDate(request.getAccountingDate()));
            appendField(sb, "externalReference", normalizeString(request.getExternalReference()));
            appendField(sb, "verificationNotes", normalizeString(request.getVerificationNotes()));
        }
        return sha256Hex(sb.toString());
    }

    public String generateOperatingExpenseFingerprint(
            UUID propertyId,
            com.homestay.pms_backend.dto.request.OperatingExpenseCreateRequest request
    ) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(propertyId));
        if (request != null) {
            appendField(sb, "vendorId", normalizeUuid(request.getVendorId()));
            appendField(sb, "expenseCategory", normalizeEnum(request.getExpenseCategory()));
            appendField(sb, "paymentType", normalizeEnum(request.getPaymentType()));
            appendField(sb, "description", normalizeString(request.getDescription()));
            appendField(sb, "vendorInvoiceNumber", normalizeString(request.getVendorInvoiceNumber()));
            appendField(sb, "evidenceReference", normalizeString(request.getEvidenceReference()));
            appendField(sb, "expenseDate", normalizeDate(request.getExpenseDate()));
            appendField(sb, "accountingDate", normalizeDate(request.getAccountingDate()));
            appendField(sb, "amount", normalizeDecimal(request.getAmount()));
            appendField(sb, "currency", normalizeString(request.getCurrency()));
        }
        return sha256Hex(sb.toString());
    }

    public String generateSupplierBillPaymentFingerprint(
            UUID propertyId,
            UUID expenseId,
            com.homestay.pms_backend.dto.request.SupplierBillPaymentCreateRequest request
    ) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(propertyId));
        appendField(sb, "expenseId", normalizeUuid(expenseId));
        if (request != null) {
            appendField(sb, "paymentMethod", normalizeEnum(request.getPaymentMethod()));
            appendField(sb, "amount", normalizeDecimal(request.getAmount()));
            appendField(sb, "currency", normalizeString(request.getCurrency()));
            appendField(sb, "paymentDate", normalizeDate(request.getPaymentDate()));
            appendField(sb, "accountingDate", normalizeDate(request.getAccountingDate()));
            appendField(sb, "externalReference", normalizeString(request.getExternalReference()));
            appendField(sb, "verificationNotes", normalizeString(request.getVerificationNotes()));
        }
        return sha256Hex(sb.toString());
    }

    public String generateAssetPolicyFingerprint(
            UUID propertyId,
            com.homestay.pms_backend.dto.request.PropertyAssetPolicyCreateRequest request
    ) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(propertyId));
        if (request != null) {
            appendField(sb, "capitalizationStatus", normalizeEnum(request.getCapitalizationStatus()));
            appendField(sb, "taxBasisStatus", normalizeEnum(request.getTaxBasisStatus()));
            appendField(sb, "capitalizationThresholdAmount", normalizeDecimal(request.getCapitalizationThresholdAmount()));
            appendField(sb, "capitalizationRuleSummary", normalizeString(request.getCapitalizationRuleSummary()));
            appendField(sb, "repairsVsCapitalPolicy", normalizeString(request.getRepairsVsCapitalPolicy()));
            appendField(sb, "inServiceDatePolicy", normalizeString(request.getInServiceDatePolicy()));
            appendField(sb, "salvageValuePolicy", normalizeString(request.getSalvageValuePolicy()));
            appendField(sb, "defaultDepreciationMethod", normalizeEnum(request.getDefaultDepreciationMethod()));
            if (request.getCategoryUsefulLivesMonths() != null) {
                request.getCategoryUsefulLivesMonths().entrySet().stream()
                        .sorted(java.util.Map.Entry.comparingByKey(Comparator.comparing(Enum::name)))
                        .forEach(e -> appendField(sb, "life." + e.getKey().name(), e.getValue() != null ? e.getValue().toString() : null));
            }
            appendField(sb, "supportingPolicyReference", normalizeString(request.getSupportingPolicyReference()));
            appendField(sb, "effectiveDate", normalizeDate(request.getEffectiveDate()));
        }
        return sha256Hex(sb.toString());
    }

    public String generateFixedAssetFingerprint(
            UUID propertyId,
            com.homestay.pms_backend.dto.request.FixedAssetCreateRequest request
    ) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(propertyId));
        if (request != null) {
            appendField(sb, "assetName", normalizeString(request.getAssetName()));
            appendField(sb, "assetCategory", normalizeEnum(request.getAssetCategory()));
            appendField(sb, "description", normalizeString(request.getDescription()));
            appendField(sb, "acquisitionMethod", normalizeEnum(request.getAcquisitionMethod()));
            appendField(sb, "acquisitionDate", normalizeDate(request.getAcquisitionDate()));
            appendField(sb, "inServiceDate", normalizeDate(request.getInServiceDate()));
            appendField(sb, "accountingDate", normalizeDate(request.getAccountingDate()));
            appendField(sb, "acquisitionCost", normalizeDecimal(request.getAcquisitionCost()));
            appendField(sb, "salvageValue", normalizeDecimal(request.getSalvageValue()));
            appendField(sb, "usefulLifeMonths", request.getUsefulLifeMonths() != null ? request.getUsefulLifeMonths().toString() : null);
            appendField(sb, "depreciationMethod", normalizeEnum(request.getDepreciationMethod()));
            appendField(sb, "currency", normalizeString(request.getCurrency()));
            appendField(sb, "vendorId", normalizeUuid(request.getVendorId()));
            appendField(sb, "roomId", normalizeUuid(request.getRoomId()));
            appendField(sb, "locationLabel", normalizeString(request.getLocationLabel()));
            appendField(sb, "externalReference", normalizeString(request.getExternalReference()));
            appendField(sb, "evidenceReference", normalizeString(request.getEvidenceReference()));
            appendField(sb, "verificationNotes", normalizeString(request.getVerificationNotes()));
        }
        return sha256Hex(sb.toString());
    }

    public String generateDepreciationPolicyFingerprint(
            UUID propertyId,
            com.homestay.pms_backend.dto.request.PropertyDepreciationPolicyCreateRequest request
    ) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(propertyId));
        if (request != null) {
            appendField(sb, "status", normalizeEnum(request.getStatus()));
            appendField(sb, "partialMonthConvention", normalizeEnum(request.getPartialMonthConvention()));
            appendField(sb, "idleAssetTreatment", normalizeEnum(request.getIdleAssetTreatment()));
            appendField(sb, "effectiveDate", normalizeDate(request.getEffectiveDate()));
            appendField(sb, "supportingPolicyReference", normalizeString(request.getSupportingPolicyReference()));
            appendField(sb, "approvalRationale", normalizeString(request.getApprovalRationale()));
        }
        return sha256Hex(sb.toString());
    }

    public String generateFixedAssetDepreciationFingerprint(
            UUID propertyId,
            UUID assetId,
            com.homestay.pms_backend.dto.request.FixedAssetDepreciationCreateRequest request
    ) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(propertyId));
        appendField(sb, "assetId", normalizeUuid(assetId));
        if (request != null) {
            LocalDate normalizedMonth = request.getDepreciationMonth() != null
                    ? request.getDepreciationMonth().withDayOfMonth(1)
                    : null;
            appendField(sb, "depreciationMonth", normalizeDate(normalizedMonth));
            appendField(sb, "accountingDate", normalizeDate(request.getAccountingDate()));
        }
        return sha256Hex(sb.toString());
    }

    public String generateRoomAssignmentReassignmentFingerprint(
            UUID propertyId,
            UUID assignmentId,
            UUID newRoomId
    ) {
        StringBuilder sb = new StringBuilder();
        appendField(sb, "propertyId", normalizeUuid(propertyId));
        appendField(sb, "assignmentId", normalizeUuid(assignmentId));
        appendField(sb, "newRoomId", normalizeUuid(newRoomId));
        return sha256Hex(sb.toString());
    }

    private void appendField(StringBuilder sb, String fieldName, String value) {
        sb.append(fieldName).append(":");
        if (value == null) {
            sb.append("-1;");
        } else {
            sb.append(value.length()).append(":").append(value).append(";");
        }
    }

    private String normalizeString(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private String normalizeEmail(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed.toLowerCase(Locale.ROOT);
    }

    private String normalizeUuid(UUID uuid) {
        return uuid != null ? uuid.toString().toLowerCase(Locale.ROOT) : null;
    }

    private String normalizeDate(LocalDate date) {
        return date != null ? date.toString() : null;
    }

    private String normalizeInt(int value) {
        return Integer.toString(value);
    }

    private String normalizeEnum(Enum<?> value) {
        return value != null ? value.name() : null;
    }

    private String normalizeDecimal(BigDecimal value) {
        if (value == null) {
            return null;
        }
        return value.stripTrailingZeros().toPlainString();
    }

    private String sha256Hex(String input) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashBytes = digest.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(64);
            for (byte b : hashBytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 algorithm not available", e);
        }
    }
}
