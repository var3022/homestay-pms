package com.homestay.pms_backend.dto.response;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Read-only property-scoped Cashbook or Bankbook statement derived from V7 general ledger lines.
 */
@Getter
@Setter
@NoArgsConstructor
public class FinanceAccountBookResponse {

    private Metadata metadata;
    private Summary summary;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
    private boolean hasNext;
    private boolean hasPrevious;
    private List<MovementItem> movements;

    @Getter
    @Setter
    @NoArgsConstructor
    public static class Metadata {
        private UUID propertyId;
        private String propertyName;
        private String currency;
        private String propertyTimezone;
        private String bookType;
        private UUID accountId;
        private String accountCode;
        private String accountName;
        private String standardMappingCode;
        private LocalDate from;
        private LocalDate to;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class Summary {
        private BigDecimal openingBalance;
        private BigDecimal periodDebitTotal;
        private BigDecimal periodCreditTotal;
        private BigDecimal periodNetMovement;
        private BigDecimal closingBalance;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class MovementItem {
        private UUID journalEntryId;
        private UUID journalLineId;
        private String entryNumber;
        private LocalDate accountingDate;
        private LocalDate transactionDate;
        private int lineNumber;
        private String entryType;
        private String entryStatus;
        private BigDecimal debitAmount;
        private BigDecimal creditAmount;
        private BigDecimal signedMovement;
        private BigDecimal runningBalance;
        private String journalDescription;
        private String lineDescription;
        private String reference;
        private String sourceType;
        private UUID sourceId;
        private UUID reversalOfEntryId;
        private UUID reversedByEntryId;
        private UUID reservationId;
        private UUID guestId;
    }
}
