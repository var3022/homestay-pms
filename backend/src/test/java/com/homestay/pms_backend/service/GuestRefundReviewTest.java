package com.homestay.pms_backend.service;

import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.security.authorization.StaffRole;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GuestRefundReviewTest {
    private final UUID property = UUID.randomUUID();
    private final UUID folio = UUID.randomUUID();
    private final UUID payment = UUID.randomUUID();
    private final UUID requester = UUID.randomUUID();
    private final UUID reviewer = UUID.randomUUID();

    private GuestRefundReview request(StaffRole role) {
        return GuestRefundReview.submit(property, folio, payment,
                GuestRefundEligibility.Source.UNAPPLIED_ADVANCE,
                new BigDecimal("400.00"), requester, role,
                "Verified cancellation and payment reversal evidence");
    }

    @Test
    void onlyOperationalRolesCanRequest() {
        for (StaffRole role : new StaffRole[]{StaffRole.SUPER_ADMIN, StaffRole.PROPERTY_ADMIN, StaffRole.RECEPTIONIST}) {
            assertThat(request(role).status()).isEqualTo(GuestRefundReview.Status.PENDING_REVIEW);
        }
        for (StaffRole role : new StaffRole[]{StaffRole.ACCOUNTANT, StaffRole.VIEWER}) {
            assertThatThrownBy(() -> request(role)).isInstanceOf(BusinessValidationException.class);
        }
        assertThat(StaffOperation.GUEST_REFUND_DISBURSE.isAuthorized(StaffRole.RECEPTIONIST)).isFalse();
        assertThat(StaffOperation.GUEST_REFUND_DISBURSE.isAuthorized(StaffRole.ACCOUNTANT)).isFalse();
    }

    @Test
    void independentAdminCanApproveOrRejectButNotBoth() {
        GuestRefundReview pending = request(StaffRole.RECEPTIONIST);
        GuestRefundReview approved = pending.approve(reviewer, StaffRole.PROPERTY_ADMIN);
        assertThat(approved.eligibleForDisbursementReview()).isTrue();
        assertThat(approved.originalPaymentId()).isEqualTo(payment);
        assertThat(approved.propertyId()).isEqualTo(property);
        assertThat(approved.reviewedBy()).isEqualTo(reviewer);
        assertThat(pending.eligibleForDisbursementReview()).isFalse();
        assertThatThrownBy(() -> approved.reject(UUID.randomUUID(), StaffRole.SUPER_ADMIN))
                .isInstanceOf(BusinessValidationException.class);
        assertThat(pending.reject(reviewer, StaffRole.SUPER_ADMIN).status())
                .isEqualTo(GuestRefundReview.Status.REJECTED);
    }

    @Test
    void rejectsSelfApprovalAndNonAdminApproval() {
        GuestRefundReview pending = request(StaffRole.PROPERTY_ADMIN);
        assertThatThrownBy(() -> pending.approve(requester, StaffRole.SUPER_ADMIN))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> pending.approve(reviewer, StaffRole.ACCOUNTANT))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> pending.reject(null, StaffRole.PROPERTY_ADMIN))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void rejectsMissingSourceReferenceAndMalformedRequest() {
        assertThatThrownBy(() -> GuestRefundReview.submit(property, folio, null,
                GuestRefundEligibility.Source.UNAPPLIED_ADVANCE, new BigDecimal("100.00"),
                requester, StaffRole.RECEPTIONIST, "Reason"))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> GuestRefundReview.submit(property, folio, payment,
                GuestRefundEligibility.Source.UNAPPLIED_ADVANCE, new BigDecimal("100.001"),
                requester, StaffRole.RECEPTIONIST, "Reason"))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> GuestRefundReview.submit(property, folio, payment,
                GuestRefundEligibility.Source.UNAPPLIED_ADVANCE, new BigDecimal("100.00"),
                requester, StaffRole.RECEPTIONIST, " "))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> new GuestRefundReview(property, folio, payment,
                GuestRefundEligibility.Source.UNAPPLIED_ADVANCE, new BigDecimal("100.00"),
                requester, requester, GuestRefundReview.Status.APPROVED, "Reason"))
                .isInstanceOf(BusinessValidationException.class);
    }
}
