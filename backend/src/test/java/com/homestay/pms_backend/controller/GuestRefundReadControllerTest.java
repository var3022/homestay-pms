package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.security.authorization.FinanceReportingAuthorizationGuard;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.security.access.AccessDeniedException;

import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class GuestRefundReadControllerTest {
    @Mock private FinanceReportingAuthorizationGuard guard;
    @Mock private JdbcTemplate jdbc;

    @Test
    void requiresPropertyScopedFinancePermissionBeforeAnySql() {
        UUID property = UUID.randomUUID();
        doThrow(new AccessDeniedException("denied")).when(guard).requireFinanceReportRead(property);
        GuestRefundReadController controller = new GuestRefundReadController(guard, jdbc);
        assertThatThrownBy(() -> controller.getRefundRequests(property))
                .isInstanceOf(AccessDeniedException.class);
        verify(jdbc, never()).query(any(String.class), any(RowMapper.class), any(UUID.class));
    }

    @Test
    void readsOnlyTheSuppliedPropertyAndReturnsEvidence() {
        UUID property = UUID.randomUUID();
        when(jdbc.query(any(String.class), any(RowMapper.class), eq(property))).thenReturn(List.of());
        GuestRefundReadController controller = new GuestRefundReadController(guard, jdbc);
        assertThat(controller.getRefundRequests(property).getBody()).isEmpty();
        verify(guard).requireFinanceReportRead(property);
        verify(jdbc).query(any(String.class), any(RowMapper.class), eq(property));
    }
}
