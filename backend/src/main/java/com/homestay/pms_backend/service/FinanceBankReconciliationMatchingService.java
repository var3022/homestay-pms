package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.request.FinanceReconciliationMatchConfirmRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationUnmatchRequest;
import com.homestay.pms_backend.dto.response.FinanceReconciliationMatchResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSuggestionResponse;
import com.homestay.pms_backend.enums.ReconciliationMatchStatus;
import org.springframework.data.domain.Page;

import java.util.UUID;

public interface FinanceBankReconciliationMatchingService {

    Page<FinanceReconciliationSuggestionResponse> listSuggestions(
            UUID propertyId,
            UUID bankAccountId,
            Integer page,
            Integer size
    );

    Page<FinanceReconciliationMatchResponse> listMatches(
            UUID propertyId,
            UUID bankAccountId,
            ReconciliationMatchStatus status,
            Integer page,
            Integer size
    );

    FinanceReconciliationMatchResponse confirmMatch(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey,
            FinanceReconciliationMatchConfirmRequest request
    );

    FinanceReconciliationMatchResponse unmatchDraftMatch(
            UUID propertyId,
            UUID bankAccountId,
            UUID matchId,
            FinanceReconciliationUnmatchRequest request
    );
}
