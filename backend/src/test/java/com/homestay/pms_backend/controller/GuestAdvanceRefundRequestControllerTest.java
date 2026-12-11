package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.security.authorization.StaffRole;
import com.homestay.pms_backend.repository.PropertyRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GuestAdvanceRefundRequestControllerTest {
    @Mock StaffAuthorizationService auth;
    @Mock PropertyRepository properties;
    @Mock JdbcTemplate jdbc;

    UUID property = UUID.randomUUID();
    UUID folio = UUID.randomUUID();
    UUID receipt = UUID.randomUUID();
    UUID staff = UUID.randomUUID();
    String key = UUID.randomUUID().toString();

    GuestAdvanceRefundRequestController controller() {
        return new GuestAdvanceRefundRequestController(auth, properties, jdbc);
    }

    GuestAdvanceRefundRequestController.AdvanceRequest request() {
        return new GuestAdvanceRefundRequestController.AdvanceRequest(
                folio, receipt, new BigDecimal("200.00"), "Guest cancelled before stay",
                "source-bank-statement-2026-01");
    }

    void principal() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.of(
                new AuthenticatedStaffPrincipal(staff, "authorized@test.local", "Finance", "Staff")));
    }

    @Test
    void requiresAuthenticatedPrincipalBeforeAnyDatabaseAccess() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller().submit(property, key, request()))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(properties, jdbc);
    }

    @Test
    void deniesUnassignedAndUnauthorizedStaffBeforeCallingRequestFunction() {
        principal();
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(false);
        assertThatThrownBy(() -> controller().submit(property, key, request()))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void deniesValidStaffWithoutOperationalRole() {
        principal();
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(true);
        when(auth.hasPropertyRole(eq(property), any(StaffRole[].class))).thenReturn(false);
        assertThatThrownBy(() -> controller().submit(property, key, request()))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void rejectsMalformedAmountsAndMissingIdempotencyBeforeAnyWrite() {
        principal();
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(true);
        when(auth.hasPropertyRole(eq(property), any(StaffRole[].class))).thenReturn(true);
        assertThatThrownBy(() -> controller().submit(property, "short",
                request())).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> controller().submit(property, key,
                new GuestAdvanceRefundRequestController.AdvanceRequest(
                        folio, receipt, new BigDecimal("200.001"), "Reason", "bank proof")))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> controller().submit(property, key,
                new GuestAdvanceRefundRequestController.AdvanceRequest(
                        folio, receipt, new BigDecimal("200.00"), " ", "bank proof")))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void persistsSourceBoundRequestWithIdentityFromAuthenticatedPrincipal() {
        principal();
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(true);
        when(auth.hasPropertyRole(eq(property), any(StaffRole[].class))).thenReturn(true);
        UUID id = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), eq(UUID.class),
                eq(property), eq(folio), eq(receipt), eq(new BigDecimal("200.00")),
                eq("Guest cancelled before stay"), eq("source-bank-statement-2026-01"),
                eq(key), eq(staff))).thenReturn(id);

        var result = controller().submit(property, key, request());
        assertThat(result.getStatusCode().value()).isEqualTo(201);
        assertThat(result.getBody()).containsEntry("requestId", id.toString())
                .containsEntry("status", "PENDING_REVIEW");
        verify(jdbc).queryForObject(anyString(), eq(UUID.class),
                eq(property), eq(folio), eq(receipt), eq(new BigDecimal("200.00")),
                eq("Guest cancelled before stay"), eq("source-bank-statement-2026-01"),
                eq(key), eq(staff));
    }
}
