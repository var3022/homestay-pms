package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.SupplierBillPaymentCreateRequest;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentResponse;
import com.homestay.pms_backend.dto.response.SupplierBillPaymentSummaryResponse;
import com.homestay.pms_backend.enums.DerivedBillPaymentStatus;
import com.homestay.pms_backend.enums.SupplierPaymentMethod;
import com.homestay.pms_backend.enums.SupplierPaymentStatus;
import com.homestay.pms_backend.security.authorization.OperatingExpenseAuthorizationGuard;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.service.SupplierBillPaymentService;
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
@DisplayName("SupplierBillPaymentController Unit Tests")
class SupplierBillPaymentControllerUnitTest {

    @Mock
    private SupplierBillPaymentService paymentService;

    @Mock
    private OperatingExpenseAuthorizationGuard authorizationGuard;

    @InjectMocks
    private SupplierBillPaymentController controller;

    private final UUID propertyId = UUID.randomUUID();
    private final UUID expenseId = UUID.randomUUID();
    private final String idempotencyKey = UUID.randomUUID().toString();

    @Test
    @DisplayName("recordPayment delegates to guard and returns 201 Created on fresh execution")
    void recordPayment_fresh_returns201Created() {
        SupplierBillPaymentCreateRequest req = new SupplierBillPaymentCreateRequest();
        req.setPaymentMethod(SupplierPaymentMethod.BANK_PAYMENT);
        req.setAmount(new BigDecimal("3000.00"));

        SupplierBillPaymentResponse resp = new SupplierBillPaymentResponse();
        resp.setId(UUID.randomUUID());
        resp.setPaymentNumber("PAY-LV-10001");
        resp.setStatus(SupplierPaymentStatus.POSTED);
        resp.setAmount(new BigDecimal("3000.00"));

        when(paymentService.recordPaymentIdempotent(eq(propertyId), eq(expenseId), eq(idempotencyKey), any(SupplierBillPaymentCreateRequest.class)))
                .thenReturn(new IdempotentResult<>(resp, false, idempotencyKey));

        ResponseEntity<SupplierBillPaymentResponse> result =
                controller.recordPayment(propertyId, expenseId, idempotencyKey, req);

        verify(authorizationGuard).requireSupplierPaymentManage(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(result.getHeaders().getFirst("Idempotency-Key")).isEqualTo(idempotencyKey);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(result.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("recordPayment on replay returns 200 OK with Idempotent-Replayed header")
    void recordPayment_replay_returns200OkWithHeader() {
        SupplierBillPaymentCreateRequest req = new SupplierBillPaymentCreateRequest();
        req.setPaymentMethod(SupplierPaymentMethod.CASH_PAYMENT);
        req.setAmount(new BigDecimal("1500.00"));

        SupplierBillPaymentResponse resp = new SupplierBillPaymentResponse();
        resp.setId(UUID.randomUUID());
        resp.setPaymentNumber("PAY-LV-10002");

        when(paymentService.recordPaymentIdempotent(eq(propertyId), eq(expenseId), eq(idempotencyKey), any(SupplierBillPaymentCreateRequest.class)))
                .thenReturn(new IdempotentResult<>(resp, true, idempotencyKey));

        ResponseEntity<SupplierBillPaymentResponse> result =
                controller.recordPayment(propertyId, expenseId, idempotencyKey, req);

        verify(authorizationGuard).requireSupplierPaymentManage(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(result.getBody()).isEqualTo(resp);
    }

    @Test
    @DisplayName("getPaymentsForBill delegates to read guard and returns 200 OK")
    void getPayments_delegatesToReadGuard_returns200Ok() {
        SupplierBillPaymentResponse resp = new SupplierBillPaymentResponse();
        resp.setId(UUID.randomUUID());
        resp.setPaymentNumber("PAY-LV-10001");

        when(paymentService.getPaymentsForBill(propertyId, expenseId)).thenReturn(List.of(resp));

        ResponseEntity<List<SupplierBillPaymentResponse>> result = controller.getPaymentsForBill(propertyId, expenseId);

        verify(authorizationGuard).requireSupplierPaymentRead(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).containsExactly(resp);
    }

    @Test
    @DisplayName("getPaymentSummaryForBill delegates to read guard and returns 200 OK")
    void getPaymentSummary_delegatesToReadGuard_returns200Ok() {
        SupplierBillPaymentSummaryResponse summary = new SupplierBillPaymentSummaryResponse();
        summary.setOperatingExpenseId(expenseId);
        summary.setDerivedPaymentStatus(DerivedBillPaymentStatus.PARTIALLY_PAID);

        when(paymentService.getPaymentSummaryForBill(propertyId, expenseId)).thenReturn(summary);

        ResponseEntity<SupplierBillPaymentSummaryResponse> result = controller.getPaymentSummaryForBill(propertyId, expenseId);

        verify(authorizationGuard).requireSupplierPaymentRead(propertyId);
        assertThat(result.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(result.getBody()).isEqualTo(summary);
    }

    @Test
    @DisplayName("RBAC policy enforces least-privilege access for SUPPLIER_PAYMENT_MANAGE and SUPPLIER_PAYMENT_READ")
    void rbacPolicy_enforcesLeastPrivilege() {
        assertThat(StaffOperation.SUPPLIER_PAYMENT_MANAGE.isAuthorized(StaffRole.SUPER_ADMIN)).isTrue();
        assertThat(StaffOperation.SUPPLIER_PAYMENT_MANAGE.isAuthorized(StaffRole.PROPERTY_ADMIN)).isTrue();
        assertThat(StaffOperation.SUPPLIER_PAYMENT_MANAGE.isAuthorized(StaffRole.ACCOUNTANT)).isFalse();
        assertThat(StaffOperation.SUPPLIER_PAYMENT_MANAGE.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.SUPPLIER_PAYMENT_MANAGE.isAuthorized(StaffRole.VIEWER)).isFalse();

        assertThat(StaffOperation.SUPPLIER_PAYMENT_READ.isAuthorized(StaffRole.SUPER_ADMIN)).isTrue();
        assertThat(StaffOperation.SUPPLIER_PAYMENT_READ.isAuthorized(StaffRole.PROPERTY_ADMIN)).isTrue();
        assertThat(StaffOperation.SUPPLIER_PAYMENT_READ.isAuthorized(StaffRole.ACCOUNTANT)).isTrue();
        assertThat(StaffOperation.SUPPLIER_PAYMENT_READ.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.SUPPLIER_PAYMENT_READ.isAuthorized(StaffRole.VIEWER)).isFalse();
    }
}
