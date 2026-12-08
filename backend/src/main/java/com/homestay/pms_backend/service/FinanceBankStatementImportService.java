package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.request.FinanceBankStatementManualImportRequest;
import com.homestay.pms_backend.dto.response.FinanceBankStatementImportResponse;
import com.homestay.pms_backend.dto.response.FinanceBankStatementLineResponse;
import org.springframework.data.domain.Page;

import java.util.UUID;

public interface FinanceBankStatementImportService {

    FinanceBankStatementImportResponse importManualStatement(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey,
            FinanceBankStatementManualImportRequest request
    );

    Page<FinanceBankStatementImportResponse> listStatementImports(
            UUID propertyId,
            UUID bankAccountId,
            Integer page,
            Integer size
    );

    FinanceBankStatementImportResponse getStatementImport(
            UUID propertyId,
            UUID bankAccountId,
            UUID importBatchId
    );

    Page<FinanceBankStatementLineResponse> listStatementLines(
            UUID propertyId,
            UUID bankAccountId,
            UUID importBatchId,
            Integer page,
            Integer size
    );
}
