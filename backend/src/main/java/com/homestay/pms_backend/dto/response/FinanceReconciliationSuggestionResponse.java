package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.StatementLineDirection;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FinanceReconciliationSuggestionResponse {

    private UUID statementLineId;
    private UUID importBatchId;
    private int lineSequence;
    private LocalDate transactionDate;
    private LocalDate valueDate;
    private StatementLineDirection direction;
    private BigDecimal amount;
    private String bankReference;
    private String narration;
    private boolean duplicateEvidenceWarning;
    private int duplicateEvidenceCount;
    private List<CandidateJournalLine> candidates;

    @Getter
    @Setter
    @NoArgsConstructor
    public static class CandidateJournalLine {
        private UUID journalLineId;
        private UUID journalEntryId;
        private String entryNumber;
        private LocalDate accountingDate;
        private LocalDate transactionDate;
        private int lineNumber;
        private String entryType;
        private String entryStatus;
        private UUID reversalOfEntryId;
        private UUID reversedByEntryId;
        private BigDecimal debitAmount;
        private BigDecimal creditAmount;
        private String reference;
        private String description;
        private int score;
        private long dateDeltaDays;
        private boolean referenceMatched;
    }
}
