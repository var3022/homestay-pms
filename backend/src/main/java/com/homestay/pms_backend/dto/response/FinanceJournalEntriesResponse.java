package com.homestay.pms_backend.dto.response;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Paginated read-only property-scoped general ledger journal drill-down response.
 */
@Getter
@Setter
@NoArgsConstructor
public class FinanceJournalEntriesResponse {

    private Metadata metadata;
    private int page;
    private int size;
    private long totalElements;
    private int totalPages;
    private boolean hasNext;
    private boolean hasPrevious;
    private List<JournalEntryItem> entries;

    @Getter
    @Setter
    @NoArgsConstructor
    public static class Metadata {
        private UUID propertyId;
        private String propertyName;
        private String currency;
        private String propertyTimezone;
        private LocalDate from;
        private LocalDate to;
        private String accountCode;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class JournalEntryItem {
        private UUID id;
        private String entryNumber;
        private LocalDate accountingDate;
        private LocalDate transactionDate;
        private String entryType;
        private String status;
        private String currency;
        private String description;
        private String reference;
        private String sourceType;
        private UUID sourceId;
        private BigDecimal totalAmount;
        private UUID reversalOfEntryId;
        private UUID reversedByEntryId;
        private List<JournalLineItem> lines;
    }

    @Getter
    @Setter
    @NoArgsConstructor
    public static class JournalLineItem {
        private UUID id;
        private int lineNumber;
        private UUID accountId;
        private String accountCode;
        private String accountName;
        private String accountType;
        private BigDecimal debitAmount;
        private BigDecimal creditAmount;
        private String description;
        private UUID reservationId;
        private UUID guestId;
        private String entityType;
        private UUID entityId;
    }
}
