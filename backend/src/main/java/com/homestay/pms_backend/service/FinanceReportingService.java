package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.response.FinanceAccountBookResponse;
import com.homestay.pms_backend.dto.response.FinanceDashboardResponse;
import com.homestay.pms_backend.dto.response.FinanceJournalEntriesResponse;
import com.homestay.pms_backend.dto.response.FinanceProfitLossResponse;

import java.util.UUID;

/**
 * Read-only property-scoped finance reporting service backed by the V7 general ledger.
 */
public interface FinanceReportingService {

    FinanceDashboardResponse getDashboard(
            UUID propertyId,
            String preset,
            String from,
            String to,
            String asOf
    );

    FinanceProfitLossResponse getProfitLoss(
            UUID propertyId,
            String from,
            String to
    );

    FinanceJournalEntriesResponse getJournalEntries(
            UUID propertyId,
            String from,
            String to,
            String accountCode,
            Integer page,
            Integer size
    );

    FinanceAccountBookResponse getCashbook(
            UUID propertyId,
            String from,
            String to,
            Integer page,
            Integer size
    );

    FinanceAccountBookResponse getBankbook(
            UUID propertyId,
            String from,
            String to,
            Integer page,
            Integer size
    );
}
