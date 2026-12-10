package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachImportRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationAttachMatchRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationDraftClassificationRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCancelRequest;
import com.homestay.pms_backend.dto.request.FinanceReconciliationSessionCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionPreviewResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSessionResponse;
import com.homestay.pms_backend.dto.response.FinanceReconciliationSnapshotResponse;
import com.homestay.pms_backend.enums.ReconciliationSessionStatus;
import org.springframework.data.domain.Page;

import java.util.UUID;

public interface FinanceBankReconciliationSessionService {

    FinanceReconciliationSessionResponse createSession(
            UUID propertyId,
            UUID bankAccountId,
            String idempotencyKey,
            FinanceReconciliationSessionCreateRequest request
    );

    Page<FinanceReconciliationSessionResponse> listSessions(
            UUID propertyId,
            UUID bankAccountId,
            ReconciliationSessionStatus status,
            Integer page,
            Integer size
    );

    FinanceReconciliationSessionResponse getSession(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId
    );

    FinanceReconciliationSessionResponse attachImport(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            FinanceReconciliationAttachImportRequest request
    );

    FinanceReconciliationSessionResponse attachMatch(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            FinanceReconciliationAttachMatchRequest request
    );

    FinanceReconciliationSessionResponse upsertDraftClassification(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            FinanceReconciliationDraftClassificationRequest request
    );

    FinanceReconciliationSessionPreviewResponse previewSession(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId
    );

    FinanceReconciliationSessionResponse cancelSession(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            FinanceReconciliationSessionCancelRequest request
    );

    FinanceReconciliationSnapshotResponse finalizeSession(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId,
            String idempotencyKey
    );

    FinanceReconciliationSnapshotResponse getSnapshot(
            UUID propertyId,
            UUID bankAccountId,
            UUID sessionId
    );
}
