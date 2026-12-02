package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.GuestArCollectionCreateRequest;
import com.homestay.pms_backend.dto.response.GuestArCollectionResponse;
import com.homestay.pms_backend.enums.PaymentMethod;
import com.homestay.pms_backend.security.authorization.FolioAuthorizationGuard;
import com.homestay.pms_backend.service.GuestArCollectionService;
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
@DisplayName("GuestArCollectionController Unit Tests")
class GuestArCollectionControllerUnitTest {

    @Mock
    private GuestArCollectionService guestArCollectionService;

    @Mock
    private FolioAuthorizationGuard folioAuthorizationGuard;

    @InjectMocks
    private GuestArCollectionController controller;

    private final UUID folioId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("POST /ar-collections returns 201 Created on fresh collection")
    void collectGuestAr_fresh_returns201() {
        GuestArCollectionCreateRequest req = new GuestArCollectionCreateRequest();
        req.setAmount(new BigDecimal("2500.00"));
        req.setPaymentMethod(PaymentMethod.CASH);

        GuestArCollectionResponse resp = new GuestArCollectionResponse();
        resp.setId(UUID.randomUUID());
        resp.setCollectionNumber("COL-LV-10001");

        when(guestArCollectionService.collectGuestArIdempotent(folioId, idempotencyKey, req))
                .thenReturn(new IdempotentResult<>(resp, false, idempotencyKey));

        ResponseEntity<GuestArCollectionResponse> response =
                controller.collectGuestAr(folioId, idempotencyKey, req);

        verify(folioAuthorizationGuard).requirePaymentRecordForFolio(folioId);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(response.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(response.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(response.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("POST /ar-collections returns 200 OK with Idempotent-Replayed on replay")
    void collectGuestAr_replay_returns200() {
        GuestArCollectionCreateRequest req = new GuestArCollectionCreateRequest();
        GuestArCollectionResponse resp = new GuestArCollectionResponse();
        resp.setCollectionNumber("COL-LV-10001");

        when(guestArCollectionService.collectGuestArIdempotent(folioId, idempotencyKey, req))
                .thenReturn(new IdempotentResult<>(resp, true, idempotencyKey));

        ResponseEntity<GuestArCollectionResponse> response =
                controller.collectGuestAr(folioId, idempotencyKey, req);

        verify(folioAuthorizationGuard).requirePaymentRecordForFolio(folioId);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
    }

    @Test
    @DisplayName("GET /ar-collections delegates to FOLIO_READ guard and service")
    void getCollections_returns200() {
        GuestArCollectionResponse resp = new GuestArCollectionResponse();
        when(guestArCollectionService.getCollectionsForFolio(folioId)).thenReturn(List.of(resp));

        ResponseEntity<List<GuestArCollectionResponse>> response = controller.getCollectionsForFolio(folioId);

        verify(folioAuthorizationGuard).requireFolioReadForFolio(folioId);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).hasSize(1);
    }
}
