package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.request.FolioLineCreateRequest;
import com.homestay.pms_backend.dto.response.FolioLineResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.enums.FolioLineStatus;
import com.homestay.pms_backend.enums.FolioLineType;
import com.homestay.pms_backend.enums.FolioStatus;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.FolioService;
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
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("FolioController Unit Tests")
class FolioControllerUnitTest {

    @Mock
    private FolioService folioService;

    @Mock
    private FolioAuthorizationGuard folioAuthorizationGuard;

    @InjectMocks
    private FolioController folioController;

    private final UUID reservationId = UUID.randomUUID();
    private final UUID folioId = UUID.randomUUID();
    private final UUID lineId = UUID.randomUUID();

    @Test
    @DisplayName("getOrCreateReservationFolio delegates to guard and returns folio")
    void getOrCreateReservationFolio_delegatesToGuardAndService() {
        FolioResponse response = new FolioResponse();
        response.setId(folioId);
        response.setFolioNumber("FOL-LVH-10001");
        response.setStatus(FolioStatus.OPEN);

        when(folioService.getOrCreateFolioForReservation(reservationId)).thenReturn(response);

        ResponseEntity<FolioResponse> result = folioController.getOrCreateReservationFolio(reservationId);

        verify(folioAuthorizationGuard).requireFolioManageForReservation(reservationId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isSameAs(response);
    }

    @Test
    @DisplayName("getReservationFolio delegates to guard and returns folio")
    void getReservationFolio_delegatesToGuardAndService() {
        FolioResponse response = new FolioResponse();
        response.setId(folioId);
        response.setFolioNumber("FOL-LVH-10001");

        when(folioService.getFolioByReservationId(reservationId)).thenReturn(response);

        ResponseEntity<FolioResponse> result = folioController.getReservationFolio(reservationId);

        verify(folioAuthorizationGuard).requireFolioReadForReservation(reservationId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isSameAs(response);
    }

    @Test
    @DisplayName("getFolioById delegates to guard and returns folio")
    void getFolioById_delegatesToGuardAndService() {
        FolioResponse response = new FolioResponse();
        response.setId(folioId);

        when(folioService.getFolioById(folioId)).thenReturn(response);

        ResponseEntity<FolioResponse> result = folioController.getFolioById(folioId);

        verify(folioAuthorizationGuard).requireFolioReadForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isSameAs(response);
    }

    @Test
    @DisplayName("addFolioLine delegates to guard and returns 201 Created")
    void addFolioLine_delegatesToGuardAndService() {
        FolioLineCreateRequest request = new FolioLineCreateRequest();
        request.setLineType(FolioLineType.FOOD_BEVERAGE);
        request.setChargeDate(LocalDate.now());
        request.setDescription("Room dining");
        request.setUnitPrice(new BigDecimal("750.00"));
        request.setQuantity(1);

        FolioLineResponse response = new FolioLineResponse();
        response.setId(lineId);
        response.setAmount(new BigDecimal("750.00"));

        when(folioService.addFolioLine(folioId, request)).thenReturn(response);

        ResponseEntity<FolioLineResponse> result = folioController.addFolioLine(folioId, request);

        verify(folioAuthorizationGuard).requireFolioManageForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getBody()).isSameAs(response);
    }

    @Test
    @DisplayName("cancelFolioLine delegates to guard and returns 200 OK")
    void cancelFolioLine_delegatesToGuardAndService() {
        FolioLineResponse response = new FolioLineResponse();
        response.setId(lineId);
        response.setStatus(FolioLineStatus.CANCELLED);

        when(folioService.cancelFolioLine(folioId, lineId, "Order cancelled")).thenReturn(response);

        ResponseEntity<FolioLineResponse> result = folioController.cancelFolioLine(folioId, lineId, "Order cancelled");

        verify(folioAuthorizationGuard).requireFolioManageForFolio(folioId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isSameAs(response);
    }
}
