package com.homestay.pms_backend.dto.response;

import com.homestay.pms_backend.enums.StatementLineDirection;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Safe duplicate warning metadata (excludes sensitive historical narration).
 */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class StatementDuplicateWarningItem {

    private int submittedLineSequence;
    private LocalDate transactionDate;
    private StatementLineDirection direction;
    private BigDecimal amount;
    private UUID existingBatchId;
    private int existingLineSequence;
}
