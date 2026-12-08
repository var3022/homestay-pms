package com.homestay.pms_backend.exception;

import com.homestay.pms_backend.dto.response.StatementDuplicateWarningItem;

import java.util.List;

public class StatementDuplicateWarningException extends RuntimeException {

    private final List<StatementDuplicateWarningItem> duplicateWarnings;

    public StatementDuplicateWarningException(
            String message,
            List<StatementDuplicateWarningItem> duplicateWarnings
    ) {
        super(message);
        this.duplicateWarnings = List.copyOf(duplicateWarnings);
    }

    public List<StatementDuplicateWarningItem> getDuplicateWarnings() {
        return duplicateWarnings;
    }
}
