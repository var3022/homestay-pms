package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.FinanceVendorCreateRequest;
import com.homestay.pms_backend.dto.request.OperatingExpenseCreateRequest;
import com.homestay.pms_backend.dto.response.FinanceVendorResponse;
import com.homestay.pms_backend.dto.response.OperatingExpenseResponse;
import com.homestay.pms_backend.enums.ExpensePaymentType;
import com.homestay.pms_backend.enums.OperatingExpenseCategory;
import com.homestay.pms_backend.enums.OperatingExpenseStatus;
import com.homestay.pms_backend.security.authorization.OperatingExpenseAuthorizationGuard;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.service.OperatingExpenseService;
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
@DisplayName("OperatingExpense & FinanceVendor Controller Unit Tests")
class OperatingExpenseControllerUnitTest {

    @Mock
    private OperatingExpenseService operatingExpenseService;

    @Mock
    private OperatingExpenseAuthorizationGuard authorizationGuard;

    @InjectMocks
    private OperatingExpenseController expenseController;

    @InjectMocks
    private FinanceVendorController vendorController;

    private final UUID propertyId = UUID.randomUUID();
    private final UUID vendorId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("registerVendor delegates to guard and returns 201 Created")
    void registerVendor_delegatesToGuard_returns201Created() {
        FinanceVendorCreateRequest req = new FinanceVendorCreateRequest();
        req.setVendorName("Nainital Power Corp");

        FinanceVendorResponse resp = new FinanceVendorResponse();
        resp.setId(vendorId);
        resp.setPropertyId(propertyId);
        resp.setVendorName("Nainital Power Corp");
        resp.setActive(true);

        when(operatingExpenseService.registerVendor(eq(propertyId), any(FinanceVendorCreateRequest.class)))
                .thenReturn(resp);

        ResponseEntity<FinanceVendorResponse> result = vendorController.registerVendor(propertyId, req);

        verify(authorizationGuard).requireExpenseManage(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("getVendorsForProperty delegates to read guard and returns 200 OK")
    void getVendors_delegatesToReadGuard_returns200Ok() {
        FinanceVendorResponse resp = new FinanceVendorResponse();
        resp.setId(vendorId);
        resp.setVendorName("Nainital Power Corp");

        when(operatingExpenseService.getVendorsForProperty(propertyId)).thenReturn(List.of(resp));

        ResponseEntity<List<FinanceVendorResponse>> result = vendorController.getVendorsForProperty(propertyId);

        verify(authorizationGuard).requireExpenseRead(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsExactly(resp);
    }

    @Test
    @DisplayName("recordExpense delegates to guard and returns 201 Created on fresh execution")
    void recordExpense_fresh_returns201Created() {
        OperatingExpenseCreateRequest req = new OperatingExpenseCreateRequest();
        req.setExpenseCategory(OperatingExpenseCategory.UTILITIES);
        req.setPaymentType(ExpensePaymentType.BANK_PAID);
        req.setAmount(new BigDecimal("4500.00"));

        OperatingExpenseResponse resp = new OperatingExpenseResponse();
        resp.setId(UUID.randomUUID());
        resp.setExpenseNumber("EXP-LV-10001");
        resp.setStatus(OperatingExpenseStatus.POSTED);
        resp.setAmount(new BigDecimal("4500.00"));

        when(operatingExpenseService.recordExpenseIdempotent(eq(propertyId), eq(idempotencyKey), any(OperatingExpenseCreateRequest.class)))
                .thenReturn(new IdempotentResult<>(resp, false, idempotencyKey));

        ResponseEntity<OperatingExpenseResponse> result = expenseController.recordExpense(propertyId, idempotencyKey, req);

        verify(authorizationGuard).requireExpenseManage(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(result.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("recordExpense on replay returns 200 OK with Idempotent-Replayed header")
    void recordExpense_replay_returns200OkWithHeader() {
        OperatingExpenseCreateRequest req = new OperatingExpenseCreateRequest();
        req.setExpenseCategory(OperatingExpenseCategory.CLEANING_SUPPLIES);
        req.setPaymentType(ExpensePaymentType.CASH_PAID);
        req.setAmount(new BigDecimal("1200.00"));

        OperatingExpenseResponse resp = new OperatingExpenseResponse();
        resp.setId(UUID.randomUUID());
        resp.setExpenseNumber("EXP-LV-10002");

        when(operatingExpenseService.recordExpenseIdempotent(eq(propertyId), eq(idempotencyKey), any(OperatingExpenseCreateRequest.class)))
                .thenReturn(new IdempotentResult<>(resp, true, idempotencyKey));

        ResponseEntity<OperatingExpenseResponse> result = expenseController.recordExpense(propertyId, idempotencyKey, req);

        verify(authorizationGuard).requireExpenseManage(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(result.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("getExpensesForProperty delegates to read guard and returns 200 OK")
    void getExpenses_delegatesToReadGuard_returns200Ok() {
        OperatingExpenseResponse resp = new OperatingExpenseResponse();
        resp.setId(UUID.randomUUID());
        resp.setExpenseNumber("EXP-LV-10001");

        when(operatingExpenseService.getExpensesForProperty(propertyId, vendorId)).thenReturn(List.of(resp));

        ResponseEntity<List<OperatingExpenseResponse>> result = expenseController.getExpensesForProperty(propertyId, vendorId);

        verify(authorizationGuard).requireExpenseRead(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsExactly(resp);
    }

    @Test
    @DisplayName("RBAC policy enforces least-privilege access for OPERATING_EXPENSE_MANAGE and OPERATING_EXPENSE_READ")
    void rbacPolicy_enforcesLeastPrivilege() {
        assertThat(StaffOperation.OPERATING_EXPENSE_MANAGE.isAuthorized(StaffRole.SUPER_ADMIN)).isTrue();
        assertThat(StaffOperation.OPERATING_EXPENSE_MANAGE.isAuthorized(StaffRole.PROPERTY_ADMIN)).isTrue();
        assertThat(StaffOperation.OPERATING_EXPENSE_MANAGE.isAuthorized(StaffRole.ACCOUNTANT)).isFalse();
        assertThat(StaffOperation.OPERATING_EXPENSE_MANAGE.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.OPERATING_EXPENSE_MANAGE.isAuthorized(StaffRole.VIEWER)).isFalse();

        assertThat(StaffOperation.OPERATING_EXPENSE_READ.isAuthorized(StaffRole.SUPER_ADMIN)).isTrue();
        assertThat(StaffOperation.OPERATING_EXPENSE_READ.isAuthorized(StaffRole.PROPERTY_ADMIN)).isTrue();
        assertThat(StaffOperation.OPERATING_EXPENSE_READ.isAuthorized(StaffRole.ACCOUNTANT)).isTrue();
        assertThat(StaffOperation.OPERATING_EXPENSE_READ.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.OPERATING_EXPENSE_READ.isAuthorized(StaffRole.VIEWER)).isFalse();
    }
}
