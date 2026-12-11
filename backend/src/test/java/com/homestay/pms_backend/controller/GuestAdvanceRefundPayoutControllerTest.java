package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.security.authorization.StaffRole;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.AccessDeniedException;

import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class GuestAdvanceRefundPayoutControllerTest {
    @Mock StaffAuthorizationService auth;
    @Mock PropertyRepository properties;
    @Mock JdbcTemplate jdbc;

    final UUID property = UUID.randomUUID();
    final UUID request = UUID.randomUUID();
    final UUID verifier = UUID.randomUUID();
    final UUID bankAccount = UUID.randomUUID();

    GuestAdvanceRefundPayoutController controller() {
        return new GuestAdvanceRefundPayoutController(auth, properties, jdbc);
    }

    GuestAdvanceRefundPayoutController.VerifiedPayoutRequest bank(boolean verified) {
        return new GuestAdvanceRefundPayoutController.VerifiedPayoutRequest(
                bankAccount, "BANK_PAYMENT", "NEFT-REF-12345", "Statement debit confirmed",
                false, verified);
    }

    void admin() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.of(
                new AuthenticatedStaffPrincipal(verifier, "verifier@test.local", "V", "R")));
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(true);
        when(auth.hasPropertyRole(eq(property), any(StaffRole[].class))).thenReturn(true);
    }

    @Test
    void unauthenticatedCannotRecordPayoutOrTouchDatabase() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller().recordVerifiedPayout(property, request, bank(true)))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(properties,jdbc);
    }

    @Test
    void unassignedStaffCannotPostPayout() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.of(
                new AuthenticatedStaffPrincipal(verifier, "verifier@test.local", "V", "R")));
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(false);
        assertThatThrownBy(() -> controller().recordVerifiedPayout(property, request, bank(true)))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void bankPaymentWithoutConfirmedDebitIsRejectedBeforeSql() {
        admin();
        assertThatThrownBy(() -> controller().recordVerifiedPayout(property, request, bank(false)))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void cashPaymentWithoutPhysicalAcknowledgementIsRejected() {
        admin();
        assertThatThrownBy(() -> controller().recordVerifiedPayout(property, request,
                new GuestAdvanceRefundPayoutController.VerifiedPayoutRequest(
                        null, "CASH_PAYMENT", null, "Cash physically returned", false, false)))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void bankPaymentWithoutSpecificRegisteredBankIsRejected() {
        admin();
        assertThatThrownBy(() -> controller().recordVerifiedPayout(property, request,
                new GuestAdvanceRefundPayoutController.VerifiedPayoutRequest(
                        null, "BANK_PAYMENT", "NEFT-REF-12345",
                        "Statement debit confirmed", false, true)))
                .isInstanceOf(RuntimeException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void bankVerificationRecordsOnlyExternalPayoutLedgerWithCurrentStaff() {
        admin();
        UUID disbursementId = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(),eq(UUID.class),
                eq(property),eq(request),eq(bankAccount),eq("BANK_PAYMENT"),eq("NEFT-REF-12345"),
                eq("Statement debit confirmed"),eq(false),eq(true),eq(verifier)))
                .thenReturn(disbursementId);

        var response = controller().recordVerifiedPayout(property, request, bank(true));
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getBody()).containsEntry("status","POSTED")
                .containsEntry("disbursementId",disbursementId.toString());
        verify(jdbc).queryForObject(anyString(),eq(UUID.class),
                eq(property),eq(request),eq(bankAccount),eq("BANK_PAYMENT"),eq("NEFT-REF-12345"),
                eq("Statement debit confirmed"),eq(false),eq(true),eq(verifier));
    }
}
