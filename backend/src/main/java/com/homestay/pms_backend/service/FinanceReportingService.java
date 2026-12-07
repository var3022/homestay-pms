package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.response.FinanceDashboardResponse;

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
}
