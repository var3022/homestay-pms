package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.AdvanceReceiptCreateRequest;
import com.homestay.pms_backend.dto.response.AdvanceReceiptResponse;
import com.homestay.pms_backend.enums.AdvanceReceiptStatus;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.enums.PaymentVerificationMode;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.AdvanceReceiptService;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("AdvanceReceiptController Unit Tests")
class AdvanceReceiptControllerUnitTest {

    @Mock
    private AdvanceReceiptService advanceReceiptService;

    @Mock
    private FolioAuthorizationGuard folioAuthorizationGuard;

    @InjectMocks
    private AdvanceReceiptController advanceReceiptController;

    private final UUID folioId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("recordAdvanceReceipt delegates to guard and returns 201 Created")
    void recordAdvanceReceipt_delegatesToGuardAndService() {
        AdvanceReceiptCreateRequest request = new AdvanceReceiptCreateRequest();
        request.setPaymentMethod(PaymentMethod.CASH);
        request.setAmount(new BigDecimal("5000.00"));

        AdvanceReceiptResponse response = new AdvanceReceiptResponse();
        response.setId(UUID.randomUUID());
        response.setReceiptNumber("REC-LVH-10001");
        response.setStatus(AdvanceReceiptStatus.POSTED);
        response.setVerificationMode(PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED);
        response.setAmount(new BigDecimal("5000.00"));

        when(advanceReceiptService.recordAdvanceReceiptIdempotent(folioId, idempotencyKey, request))
                .thenReturn(new com.homestay.pms_backend.dto.IdempotentResult<>(response, false, idempotencyKey));

        ResponseEntity<AdvanceReceiptResponse> result = advanceReceiptController.recordAdvanceReceipt(
                folioId, idempotencyKey, request
        );

        verify(folioAuthorizationGuard).requirePaymentRecordForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(result.getBody()).isSameAs(response);
    }

    @Test
    @DisplayName("recordAdvanceReceipt on exact replay returns 200 OK and Idempotent-Replayed header")
    void recordAdvanceReceipt_onReplay_returns200OkWithReplayedHeader() {
        AdvanceReceiptCreateRequest request = new AdvanceReceiptCreateRequest();
        request.setPaymentMethod(PaymentMethod.CASH);
        request.setAmount(new BigDecimal("5000.00"));

        AdvanceReceiptResponse response = new AdvanceReceiptResponse();
        response.setId(UUID.randomUUID());
        response.setReceiptNumber("REC-LVH-10001");
        response.setStatus(AdvanceReceiptStatus.POSTED);
        response.setVerificationMode(PaymentVerificationMode.PHYSICAL_CASH_ACKNOWLEDGED);
        response.setAmount(new BigDecimal("5000.00"));

        when(advanceReceiptService.recordAdvanceReceiptIdempotent(folioId, idempotencyKey, request))
                .thenReturn(new com.homestay.pms_backend.dto.IdempotentResult<>(response, true, idempotencyKey));

        ResponseEntity<AdvanceReceiptResponse> result = advanceReceiptController.recordAdvanceReceipt(
                folioId, idempotencyKey, request
        );

        verify(folioAuthorizationGuard).requirePaymentRecordForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(result.getBody()).isSameAs(response);
    }

    @Test
    @DisplayName("getAdvanceReceiptsForFolio delegates to guard and returns 200 OK")
    void getAdvanceReceiptsForFolio_delegatesToGuardAndService() {
        AdvanceReceiptResponse response = new AdvanceReceiptResponse();
        response.setId(UUID.randomUUID());

        when(advanceReceiptService.getAdvanceReceiptsForFolio(folioId)).thenReturn(List.of(response));

        ResponseEntity<List<AdvanceReceiptResponse>> result = advanceReceiptController.getAdvanceReceiptsForFolio(folioId);

        verify(folioAuthorizationGuard).requireFolioReadForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsExactly(response);
    }
}
