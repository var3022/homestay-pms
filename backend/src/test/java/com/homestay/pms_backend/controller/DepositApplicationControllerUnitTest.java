package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.DepositApplicationRequest;
import com.homestay.pms_backend.dto.response.DepositApplicationResponse;
import com.homestay.pms_backend.enums.DepositApplicationStatus;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.DepositApplicationService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("DepositApplicationController Unit Tests")
class DepositApplicationControllerUnitTest {

    @Mock
    private DepositApplicationService depositApplicationService;

    @Mock
    private FolioAuthorizationGuard folioAuthorizationGuard;

    @InjectMocks
    private DepositApplicationController controller;

    private final UUID folioId = UUID.randomUUID();
    private final UUID receiptId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("applyDeposit delegates to guard and returns 201 Created on fresh execution")
    void applyDeposit_delegatesToGuardAndService_returns201Created() {
        DepositApplicationRequest request = new DepositApplicationRequest();
        request.setAdvanceReceiptId(receiptId);
        request.setAmount(new BigDecimal("2000.00"));

        DepositApplicationResponse response = new DepositApplicationResponse();
        response.setId(UUID.randomUUID());
        response.setApplicationNumber("APP-LVH-10001");
        response.setStatus(DepositApplicationStatus.POSTED);
        response.setAmount(new BigDecimal("2000.00"));

        when(depositApplicationService.applyDepositIdempotent(eq(folioId), eq(idempotencyKey), any(DepositApplicationRequest.class)))
                .thenReturn(new IdempotentResult<>(response, false, idempotencyKey));

        ResponseEntity<DepositApplicationResponse> result = controller.applyDeposit(folioId, idempotencyKey, request);

        verify(folioAuthorizationGuard).requireDepositApplicationPostForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(result.getBody()).isEqualTo(response);
    }

    @Test
    @DisplayName("applyDeposit on replay returns 200 OK and Idempotent-Replayed header")
    void applyDeposit_onReplay_returns200OkWithHeader() {
        DepositApplicationRequest request = new DepositApplicationRequest();
        request.setAdvanceReceiptId(receiptId);
        request.setAmount(new BigDecimal("2000.00"));

        DepositApplicationResponse response = new DepositApplicationResponse();
        response.setId(UUID.randomUUID());
        response.setApplicationNumber("APP-LVH-10001");
        response.setStatus(DepositApplicationStatus.POSTED);
        response.setAmount(new BigDecimal("2000.00"));

        when(depositApplicationService.applyDepositIdempotent(eq(folioId), eq(idempotencyKey), any(DepositApplicationRequest.class)))
                .thenReturn(new IdempotentResult<>(response, true, idempotencyKey));

        ResponseEntity<DepositApplicationResponse> result = controller.applyDeposit(folioId, idempotencyKey, request);

        verify(folioAuthorizationGuard).requireDepositApplicationPostForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(result.getBody()).isEqualTo(response);
    }

    @Test
    @DisplayName("getDepositApplications delegates to guard and returns 200 OK")
    void getDepositApplications_delegatesToGuardAndService_returns200Ok() {
        DepositApplicationResponse response = new DepositApplicationResponse();
        response.setId(UUID.randomUUID());
        response.setApplicationNumber("APP-LVH-10001");

        when(depositApplicationService.getDepositApplicationsForFolio(folioId))
                .thenReturn(List.of(response));

        ResponseEntity<List<DepositApplicationResponse>> result = controller.getDepositApplications(folioId);

        verify(folioAuthorizationGuard).requireFolioReadForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsExactly(response);
    }
}
