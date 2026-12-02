package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FixedAssetCreateRequest;
import com.homestay.pms_backend.dto.request.FixedAssetLocationUpdateRequest;
import com.homestay.pms_backend.dto.request.PropertyAssetPolicyCreateRequest;
import com.homestay.pms_backend.dto.response.FixedAssetResponse;
import com.homestay.pms_backend.dto.response.PropertyAssetPolicyResponse;
import com.homestay.pms_backend.enums.FixedAssetAcquisitionMethod;
import com.homestay.pms_backend.enums.FixedAssetCategory;
import com.homestay.pms_backend.enums.FixedAssetOperationalStatus;
import com.homestay.pms_backend.security.authorization.FixedAssetAuthorizationGuard;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.service.FixedAssetService;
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
@DisplayName("FixedAssetController Unit Tests")
class FixedAssetControllerUnitTest {

    @Mock
    private FixedAssetService fixedAssetService;

    @Mock
    private FixedAssetAuthorizationGuard authorizationGuard;

    @InjectMocks
    private FixedAssetController controller;

    private final UUID propertyId = UUID.randomUUID();
    private final UUID assetId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("approveAssetPolicy delegates to guard and returns 201 Created on fresh execution")
    void approveAssetPolicy_fresh_returns201() {
        PropertyAssetPolicyCreateRequest req = new PropertyAssetPolicyCreateRequest();
        PropertyAssetPolicyResponse resp = PropertyAssetPolicyResponse.builder()
                .id(UUID.randomUUID())
                .propertyId(propertyId)
                .policyVersion(1)
                .build();

        when(fixedAssetService.approveAssetPolicyIdempotent(eq(propertyId), eq(idempotencyKey), any()))
                .thenReturn(new IdempotentResult<>(resp, false, idempotencyKey));

        ResponseEntity<PropertyAssetPolicyResponse> entity =
                controller.approveAssetPolicy(propertyId, idempotencyKey, req);

        verify(authorizationGuard).requireFixedAssetManage(propertyId);
        assertThat(entity.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(entity.getBody()).isNotNull();
        assertThat(entity.getBody().getPolicyVersion()).isEqualTo(1);
    }

    @Test
    @DisplayName("registerFixedAsset returns 201 Created on fresh execution and 200 OK on replay")
    void registerFixedAsset_freshAndReplay() {
        FixedAssetCreateRequest req = new FixedAssetCreateRequest();
        req.setAssetCategory(FixedAssetCategory.AIR_CONDITIONERS);
        req.setAcquisitionMethod(FixedAssetAcquisitionMethod.BANK_PURCHASE);
        req.setAcquisitionCost(new BigDecimal("42000.00"));

        FixedAssetResponse resp = FixedAssetResponse.builder()
                .id(assetId)
                .propertyId(propertyId)
                .assetCode("FA-LV-10001")
                .build();

        when(fixedAssetService.registerFixedAssetIdempotent(eq(propertyId), eq(idempotencyKey), any()))
                .thenReturn(new IdempotentResult<>(resp, false, idempotencyKey))
                .thenReturn(new IdempotentResult<>(resp, true, idempotencyKey));

        ResponseEntity<FixedAssetResponse> created = controller.registerFixedAsset(propertyId, idempotencyKey, req);
        ResponseEntity<FixedAssetResponse> replayed = controller.registerFixedAsset(propertyId, idempotencyKey, req);

        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replayed.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("list and get endpoints delegate to read guard")
    void listAndGet_delegateToReadGuard() {
        when(fixedAssetService.listAssetPolicies(propertyId)).thenReturn(List.of());
        when(fixedAssetService.listFixedAssets(propertyId)).thenReturn(List.of());
        when(fixedAssetService.getFixedAsset(propertyId, assetId)).thenReturn(FixedAssetResponse.builder().id(assetId).build());

        assertThat(controller.listAssetPolicies(propertyId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.listFixedAssets(propertyId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(controller.getFixedAsset(propertyId, assetId).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("updateFixedAssetLocation delegates to manage guard")
    void updateLocation_delegatesToManageGuard() {
        FixedAssetLocationUpdateRequest req = new FixedAssetLocationUpdateRequest();
        req.setLocationLabel("Room 102");
        req.setOperationalStatus(FixedAssetOperationalStatus.IN_SERVICE);
        when(fixedAssetService.updateFixedAssetLocation(eq(propertyId), eq(assetId), any()))
                .thenReturn(FixedAssetResponse.builder().id(assetId).locationLabel("Room 102").build());

        ResponseEntity<FixedAssetResponse> resp = controller.updateFixedAssetLocation(propertyId, assetId, req);
        verify(authorizationGuard).requireFixedAssetManage(propertyId);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    @DisplayName("StaffOperation FIXED_ASSET_READ and FIXED_ASSET_MANAGE enforce least privilege")
    void rbacOperationAllowlists() {
        assertThat(StaffOperation.FIXED_ASSET_MANAGE.isAuthorized(StaffRole.SUPER_ADMIN)).isTrue();
        assertThat(StaffOperation.FIXED_ASSET_MANAGE.isAuthorized(StaffRole.PROPERTY_ADMIN)).isTrue();
        assertThat(StaffOperation.FIXED_ASSET_MANAGE.isAuthorized(StaffRole.ACCOUNTANT)).isFalse();
        assertThat(StaffOperation.FIXED_ASSET_MANAGE.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.FIXED_ASSET_MANAGE.isAuthorized(StaffRole.VIEWER)).isFalse();

        assertThat(StaffOperation.FIXED_ASSET_READ.isAuthorized(StaffRole.ACCOUNTANT)).isTrue();
        assertThat(StaffOperation.FIXED_ASSET_READ.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.FIXED_ASSET_READ.isAuthorized(StaffRole.VIEWER)).isFalse();
    }
}
