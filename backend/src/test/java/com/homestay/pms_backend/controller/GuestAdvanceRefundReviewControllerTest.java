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
class GuestAdvanceRefundReviewControllerTest {
    @Mock StaffAuthorizationService auth;
    @Mock PropertyRepository properties;
    @Mock JdbcTemplate jdbc;
    final UUID property = UUID.randomUUID(), request = UUID.randomUUID(), actor = UUID.randomUUID();

    GuestAdvanceRefundReviewController controller() {
        return new GuestAdvanceRefundReviewController(auth, properties, jdbc);
    }

    GuestAdvanceRefundReviewController.ReviewRequest payload(String choice) {
        return new GuestAdvanceRefundReviewController.ReviewRequest(
                choice, "Evidence checked by independent approver", "signed-document-204");
    }

    @Test
    void unauthenticatedReviewerCannotTouchDatabase() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.empty());
        assertThatThrownBy(() -> controller().review(property, request, payload("APPROVED")))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(jdbc, properties);
    }

    @Test
    void receptionistCannotReviewEvenWithPropertyAssignment() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.of(
                new AuthenticatedStaffPrincipal(actor, "review@test.local", "A", "B")));
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(true);
        when(auth.hasPropertyRole(eq(property), any(StaffRole[].class))).thenReturn(false);
        assertThatThrownBy(() -> controller().review(property, request, payload("APPROVED")))
                .isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void rejectsInvalidReviewBeforeAnyDatabaseWrite() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.of(
                new AuthenticatedStaffPrincipal(actor, "review@test.local", "A", "B")));
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(true);
        when(auth.hasPropertyRole(eq(property), any(StaffRole[].class))).thenReturn(true);
        assertThatThrownBy(() -> controller().review(property, request, payload("DISBURSED")))
                .isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> controller().review(property, request,
                new GuestAdvanceRefundReviewController.ReviewRequest(
                        "APPROVED", "", "evidence"))).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void persistReviewUsesCurrentAuthenticatedReviewerOnly() {
        when(auth.getCurrentPrincipal()).thenReturn(Optional.of(
                new AuthenticatedStaffPrincipal(actor, "review@test.local", "A", "B")));
        when(properties.existsById(property)).thenReturn(true);
        when(auth.isAssignedToProperty(property)).thenReturn(true);
        when(auth.hasPropertyRole(eq(property), any(StaffRole[].class))).thenReturn(true);
        UUID decisionId = UUID.randomUUID();
        when(jdbc.queryForObject(anyString(), eq(UUID.class), eq(property),
                eq(request), eq("REJECTED"), eq("Evidence checked by independent approver"),
                eq("signed-document-204"), eq(actor))).thenReturn(decisionId);
        var response = controller().review(property, request, payload("REJECTED"));
        assertThat(response.getStatusCode().value()).isEqualTo(201);
        assertThat(response.getBody()).containsEntry("decision", "REJECTED")
                .containsEntry("decisionId", decisionId.toString());
        verify(jdbc).queryForObject(anyString(), eq(UUID.class), eq(property),
                eq(request), eq("REJECTED"), eq("Evidence checked by independent approver"),
                eq("signed-document-204"), eq(actor));
    }
}
