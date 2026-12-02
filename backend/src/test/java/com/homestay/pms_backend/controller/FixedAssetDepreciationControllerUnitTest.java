package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetDepreciationCreateRequest;
import com.homestay.pms_backend.dto.request.PropertyDepreciationPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetDepreciationEntryResponse;
import com.homestay.pms_backend.dto.response.FixedAssetFinancialSummaryResponse;
import com.homestay.pms_backend.dto.response.PropertyDepreciationPolicyResponse;
import com.homestay.pms_backend.security.authorization.FixedAssetAuthorizationGuard;
import com.homestay.pms_backend.service.FixedAssetDepreciationService;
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
@DisplayName("FixedAssetDepreciationController Unit Tests")
class FixedAssetDepreciationControllerUnitTest {

    @Mock
    private FixedAssetDepreciationService depreciationService;

    @Mock
    private FixedAssetAuthorizationGuard authorizationGuard;

    @InjectMocks
    private FixedAssetDepreciationController controller;

    private final UUID propertyId = UUID.randomUUID();
    private final UUID assetId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("approveDepreciationPolicy delegates to manage guard and returns 201 Created")
    void approvePolicy_returns201() {
        PropertyDepreciationPolicyCreateRequest req = new PropertyDepreciationPolicyCreateRequest();
        PropertyDepreciationPolicyResponse resp = PropertyDepreciationPolicyResponse.builder()
                .id(UUID.randomUUID())
                .propertyId(propertyId)
                .policyVersion(1)
                .build();

        when(depreciationService.approveDepreciationPolicyIdempotent(eq(propertyId), eq(idempotencyKey), any()))
                .thenReturn(new IdempotentResult<>(resp, false, idempotencyKey));

        ResponseEntity<PropertyDepreciationPolicyResponse> entity =
                controller.approveDepreciationPolicy(propertyId, idempotencyKey, req);

        verify(authorizationGuard).requireFixedAssetManage(propertyId);
        assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    @DisplayName("postMonthlyDepreciation returns 201 on fresh and 200 on replay")
    void postDepreciation_freshAndReplay() {
        FixedAssetDepreciationCreateRequest req = new FixedAssetDepreciationCreateRequest();
        req.setDepreciationMonth(LocalDate.of(2026, 10, 1));
        FixedAssetDepreciationEntryResponse resp = FixedAssetDepreciationEntryResponse.builder()
                .id(UUID.randomUUID())
                .depreciationAmount(new BigDecimal("1000.00"))
                .build();

        when(depreciationService.postMonthlyDepreciationIdempotent(eq(propertyId), eq(assetId), eq(idempotencyKey), any()))
                .thenReturn(new IdempotentResult<>(resp, false, idempotencyKey))
                .thenReturn(new IdempotentResult<>(resp, true, idempotencyKey));

        ResponseEntity<FixedAssetDepreciationEntryResponse> created =
                controller.postMonthlyDepreciation(propertyId, assetId, idempotencyKey, req);
        ResponseEntity<FixedAssetDepreciationEntryResponse> replayed =
                controller.postMonthlyDepreciation(propertyId, assetId, idempotencyKey, req);

        verify(authorizationGuard, org.mockito.Mockito.times(2)).requireFixedAssetManage(propertyId);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replayed.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("read endpoints delegate to read guard")
    void readEndpoints_delegateToReadGuard() {
        when(depreciationService.listDepreciationPolicies(propertyId)).thenReturn(List.of());
        when(depreciationService.listDepreciationEntries(propertyId, assetId)).thenReturn(List.of());
        when(depreciationService.getAssetFinancialSummary(propertyId, assetId))
                .thenReturn(FixedAssetFinancialSummaryResponse.builder().fixedAssetId(assetId).build());

        assertThat(controller.listDepreciationPolicies(propertyId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.listDepreciationEntries(propertyId, assetId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.getAssetFinancialSummary(propertyId, assetId).getStatusCode()).isEqualTo(HttpStatus.OK);

        verify(authorizationGuard, org.mockito.Mockito.times(3)).requireFixedAssetRead(propertyId);
    }
}
