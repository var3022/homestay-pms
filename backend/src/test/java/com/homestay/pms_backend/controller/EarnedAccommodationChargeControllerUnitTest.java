package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.EarnedChargePostRequest;
import com.homestay.pms_backend.dto.response.EarnedAccommodationChargeResponse;
import com.homestay.pms_backend.enums.EarnedChargeStatus;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.EarnedAccommodationChargeService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("EarnedAccommodationChargeController Unit Tests")
class EarnedAccommodationChargeControllerUnitTest {

    @Mock
    private EarnedAccommodationChargeService chargeService;

    @Mock
    private FolioAuthorizationGuard folioAuthorizationGuard;

    @InjectMocks
    private EarnedAccommodationChargeController chargeController;

    private final UUID folioId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("postEarnedAccommodationCharges delegates to guard and returns 201 Created")
    void postEarnedAccommodationCharges_delegatesToGuardAndService() {
        EarnedChargePostRequest request = new EarnedChargePostRequest();
        request.setServiceDate(LocalDate.of(2026, 11, 10));

        EarnedAccommodationChargeResponse response = new EarnedAccommodationChargeResponse();
        response.setId(UUID.randomUUID());
        response.setChargeNumber("CHG-LVH-10001");
        response.setStatus(EarnedChargeStatus.POSTED);
        response.setAmount(new BigDecimal("3500.00"));
        response.setServiceDate(LocalDate.of(2026, 11, 10));

        when(chargeService.postEarnedAccommodationChargesIdempotent(eq(folioId), eq(idempotencyKey), any(EarnedChargePostRequest.class)))
                .thenReturn(new IdempotentResult<>(List.of(response), false, idempotencyKey));

        ResponseEntity<List<EarnedAccommodationChargeResponse>> result = chargeController.postEarnedAccommodationCharges(
                folioId, idempotencyKey, request
        );

        verify(folioAuthorizationGuard).requireEarnedChargePostForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(result.getBody()).containsExactly(response);
    }

    @Test
    @DisplayName("postEarnedAccommodationCharges on replay returns 200 OK and Idempotent-Replayed header")
    void postEarnedAccommodationCharges_onReplay_returns200OkWithReplayedHeader() {
        EarnedChargePostRequest request = new EarnedChargePostRequest();

        EarnedAccommodationChargeResponse response = new EarnedAccommodationChargeResponse();
        response.setId(UUID.randomUUID());
        response.setChargeNumber("CHG-LVH-10001");
        response.setStatus(EarnedChargeStatus.POSTED);
        response.setAmount(new BigDecimal("3500.00"));

        when(chargeService.postEarnedAccommodationChargesIdempotent(eq(folioId), eq(idempotencyKey), any(EarnedChargePostRequest.class)))
                .thenReturn(new IdempotentResult<>(List.of(response), true, idempotencyKey));

        ResponseEntity<List<EarnedAccommodationChargeResponse>> result = chargeController.postEarnedAccommodationCharges(
                folioId, idempotencyKey, request
        );

        verify(folioAuthorizationGuard).requireEarnedChargePostForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(result.getBody()).containsExactly(response);
    }

    @Test
    @DisplayName("getEarnedChargesForFolio delegates to guard and returns 200 OK")
    void getEarnedChargesForFolio_delegatesToGuardAndService() {
        EarnedAccommodationChargeResponse response = new EarnedAccommodationChargeResponse();
        response.setId(UUID.randomUUID());
        response.setChargeNumber("CHG-LVH-10001");

        when(chargeService.getEarnedChargesForFolio(folioId))
                .thenReturn(List.of(response));

        ResponseEntity<List<EarnedAccommodationChargeResponse>> result =
                chargeController.getEarnedChargesForFolio(folioId);

        verify(folioAuthorizationGuard).requireFolioReadForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsExactly(response);
    }

    @Test
    @DisplayName("getFolioFinancialSummary delegates to guard and returns 200 OK")
    void getFolioFinancialSummary_delegatesToGuardAndService() {
        com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse summary =
                new com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse();
        summary.setFolioId(folioId);
        summary.setFolioNumber("FOL-LVH-10001");
        summary.setPostedEarnedCharges(new BigDecimal("7000.00"));
        summary.setLedgerReconciled(true);

        when(chargeService.getFolioFinancialSummary(folioId)).thenReturn(summary);

        ResponseEntity<com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse> result =
                chargeController.getFolioFinancialSummary(folioId);

        verify(folioAuthorizationGuard).requireFolioReadForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isSameAs(summary);
    }
}
