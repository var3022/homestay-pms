package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.OwnerCapitalContributionRequest;
import com.homestay.pms_backend.dto.request.PropertyOwnerCreateRequest;
import com.homestay.pms_backend.dto.response.OwnerCapitalContributionResponse;
import com.homestay.pms_backend.dto.response.PropertyOwnerResponse;
import com.homestay.pms_backend.enums.OwnerContributionMethod;
import com.homestay.pms_backend.enums.OwnerContributionStatus;
import com.homestay.pms_backend.security.authorization.OwnerCapitalAuthorizationGuard;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.service.OwnerCapitalService;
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
@DisplayName("OwnerCapital & PropertyOwner Controller Unit Tests")
class OwnerCapitalControllerUnitTest {

    @Mock
    private OwnerCapitalService ownerCapitalService;

    @Mock
    private OwnerCapitalAuthorizationGuard authorizationGuard;

    @InjectMocks
    private OwnerCapitalController capitalController;

    @InjectMocks
    private PropertyOwnerController ownerController;

    private final UUID propertyId = UUID.randomUUID();
    private final UUID ownerId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("registerOwner delegates to guard and returns 201 Created")
    void registerOwner_delegatesToGuard_returns201Created() {
        PropertyOwnerCreateRequest req = new PropertyOwnerCreateRequest();
        req.setOwnerName("Aarav Sharma");

        PropertyOwnerResponse resp = new PropertyOwnerResponse();
        resp.setId(ownerId);
        resp.setPropertyId(propertyId);
        resp.setOwnerName("Aarav Sharma");
        resp.setActive(true);

        when(ownerCapitalService.registerOwner(eq(propertyId), any(PropertyOwnerCreateRequest.class))).thenReturn(resp);

        ResponseEntity<PropertyOwnerResponse> result = ownerController.registerOwner(propertyId, req);

        verify(authorizationGuard).requireOwnerCapitalManage(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("getOwnersForProperty delegates to read guard and returns 200 OK")
    void getOwners_delegatesToReadGuard_returns200Ok() {
        PropertyOwnerResponse resp = new PropertyOwnerResponse();
        resp.setId(ownerId);
        resp.setOwnerName("Aarav Sharma");

        when(ownerCapitalService.getOwnersForProperty(propertyId)).thenReturn(List.of(resp));

        ResponseEntity<List<PropertyOwnerResponse>> result = ownerController.getOwnersForProperty(propertyId);

        verify(authorizationGuard).requireOwnerCapitalRead(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsExactly(resp);
    }

    @Test
    @DisplayName("recordContribution delegates to guard and returns 201 Created on fresh execution")
    void recordContribution_fresh_returns201Created() {
        OwnerCapitalContributionRequest req = new OwnerCapitalContributionRequest();
        req.setOwnerId(ownerId);
        req.setContributionMethod(OwnerContributionMethod.BANK_CONTRIBUTION);
        req.setAmount(new BigDecimal("500000.00"));

        OwnerCapitalContributionResponse resp = new OwnerCapitalContributionResponse();
        resp.setId(UUID.randomUUID());
        resp.setContributionNumber("CAP-LV-10001");
        resp.setStatus(OwnerContributionStatus.POSTED);
        resp.setAmount(new BigDecimal("500000.00"));

        when(ownerCapitalService.recordContributionIdempotent(eq(propertyId), eq(idempotencyKey), any(OwnerCapitalContributionRequest.class)))
                .thenReturn(new IdempotentResult<>(resp, false, idempotencyKey));

        ResponseEntity<OwnerCapitalContributionResponse> result =
                capitalController.recordContribution(propertyId, idempotencyKey, req);

        verify(authorizationGuard).requireOwnerCapitalManage(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotency-Replayed")).isNull();
        assertThat(result.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("recordContribution on replay returns 200 OK with Idempotent-Replayed header")
    void recordContribution_replay_returns200OkWithHeader() {
        OwnerCapitalContributionRequest req = new OwnerCapitalContributionRequest();
        req.setOwnerId(ownerId);
        req.setContributionMethod(OwnerContributionMethod.CASH_CONTRIBUTION);
        req.setAmount(new BigDecimal("50000.00"));

        OwnerCapitalContributionResponse resp = new OwnerCapitalContributionResponse();
        resp.setId(UUID.randomUUID());
        resp.setContributionNumber("CAP-LV-10002");

        when(ownerCapitalService.recordContributionIdempotent(eq(propertyId), eq(idempotencyKey), any(OwnerCapitalContributionRequest.class)))
                .thenReturn(new IdempotentResult<>(resp, true, idempotencyKey));

        ResponseEntity<OwnerCapitalContributionResponse> result =
                capitalController.recordContribution(propertyId, idempotencyKey, req);

        verify(authorizationGuard).requireOwnerCapitalManage(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(result.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("getContributionsForProperty delegates to read guard and returns 200 OK")
    void getContributions_delegatesToReadGuard_returns200Ok() {
        OwnerCapitalContributionResponse resp = new OwnerCapitalContributionResponse();
        resp.setId(UUID.randomUUID());
        resp.setContributionNumber("CAP-LV-10001");

        when(ownerCapitalService.getContributionsForProperty(propertyId, ownerId)).thenReturn(List.of(resp));

        ResponseEntity<List<OwnerCapitalContributionResponse>> result =
                capitalController.getContributionsForProperty(propertyId, ownerId);

        verify(authorizationGuard).requireOwnerCapitalRead(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsExactly(resp);
    }

    @Test
    @DisplayName("RBAC policy enforces least-privilege access for OWNER_CAPITAL_MANAGE and OWNER_CAPITAL_READ")
    void rbacPolicy_enforcesLeastPrivilege() {
        assertThat(StaffOperation.OWNER_CAPITAL_MANAGE.isAuthorized(StaffRole.SUPER_ADMIN)).isTrue();
        assertThat(StaffOperation.OWNER_CAPITAL_MANAGE.isAuthorized(StaffRole.PROPERTY_ADMIN)).isTrue();
        assertThat(StaffOperation.OWNER_CAPITAL_MANAGE.isAuthorized(StaffRole.ACCOUNTANT)).isFalse();
        assertThat(StaffOperation.OWNER_CAPITAL_MANAGE.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.OWNER_CAPITAL_MANAGE.isAuthorized(StaffRole.VIEWER)).isFalse();

        assertThat(StaffOperation.OWNER_CAPITAL_READ.isAuthorized(StaffRole.SUPER_ADMIN)).isTrue();
        assertThat(StaffOperation.OWNER_CAPITAL_READ.isAuthorized(StaffRole.PROPERTY_ADMIN)).isTrue();
        assertThat(StaffOperation.OWNER_CAPITAL_READ.isAuthorized(StaffRole.ACCOUNTANT)).isTrue();
        assertThat(StaffOperation.OWNER_CAPITAL_READ.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.OWNER_CAPITAL_READ.isAuthorized(StaffRole.VIEWER)).isFalse();
    }
}
