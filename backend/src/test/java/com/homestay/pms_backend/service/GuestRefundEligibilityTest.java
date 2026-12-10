package com.homestay.pms_backend.service;

import com.homestay.pms_backend.exception.BusinessValidationException;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class GuestRefundEligibilityTest {
    private static BigDecimal inr(String value) { return new BigDecimal(value); }

    @Test
    void onlyUnappliedAdvanceIsRefundable() {
        BigDecimal available = GuestRefundEligibility.remainingAdvance(inr("5000.00"), inr("3000.00"), inr("500.00"));
        assertThat(available).isEqualByComparingTo("1500.00");
        assertThat(GuestRefundEligibility.validateRequest(GuestRefundEligibility.Source.UNAPPLIED_ADVANCE,
                inr("1500.00"), available, inr("0.00"))).isEqualByComparingTo("1500.00");
        assertThatThrownBy(() -> GuestRefundEligibility.validateRequest(GuestRefundEligibility.Source.UNAPPLIED_ADVANCE,
                inr("1500.01"), available, inr("10000.00")))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void collectedGuestArCannotBeRefundedWithoutPostedCredit() {
        assertThat(GuestRefundEligibility.remainingArCredit(inr("8000.00"), inr("0.00"), inr("0.00")))
                .isEqualByComparingTo("0.00");
        assertThatThrownBy(() -> GuestRefundEligibility.validateRequest(
                GuestRefundEligibility.Source.AR_OVERPAYMENT_CREDIT, inr("1.00"), inr("9000.00"), inr("0.00")))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void approvedPostedArCreditIsBoundedByCollectionsAndPriorRefunds() {
        assertThat(GuestRefundEligibility.remainingArCredit(inr("4000.00"), inr("1200.00"), inr("200.00")))
                .isEqualByComparingTo("1000.00");
        assertThatThrownBy(() -> GuestRefundEligibility.remainingArCredit(inr("1000.00"), inr("1200.00"), inr("0.00")))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> GuestRefundEligibility.remainingArCredit(inr("4000.00"), inr("1200.00"), inr("1200.01")))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void inconsistentAdvanceBalancesFailClosed() {
        assertThatThrownBy(() -> GuestRefundEligibility.remainingAdvance(inr("1000.00"), inr("800.00"), inr("300.00")))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void negativeFractionalNullOrZeroRequestsFailClosed() {
        assertThatThrownBy(() -> GuestRefundEligibility.remainingAdvance(inr("-1"), inr("0"), inr("0")))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> GuestRefundEligibility.remainingArCredit(inr("1.001"), inr("0"), inr("0")))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> GuestRefundEligibility.validateRequest(GuestRefundEligibility.Source.UNAPPLIED_ADVANCE,
                inr("0"), inr("10"), inr("0")))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> GuestRefundEligibility.validateRequest(null, inr("1"), inr("10"), inr("0")))
                .isInstanceOf(BusinessValidationException.class);
        assertThatThrownBy(() -> GuestRefundEligibility.validateRequest(GuestRefundEligibility.Source.UNAPPLIED_ADVANCE,
                null, inr("10"), inr("0")))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void cannotRefundAnotherReceiptsMoneyUsingFolioWideBalance() {
        // Guest has ₹10,000 on the folio, but this original receipt was only ₹2,000.
        assertThat(GuestRefundEligibility.remainingOriginalAdvanceReceipt(
                inr("2000.00"), inr("500.00"), inr("200.00"), inr("9300.00")))
                .isEqualByComparingTo("1300.00");
        assertThatThrownBy(() -> GuestRefundEligibility.validateRequest(
                GuestRefundEligibility.Source.UNAPPLIED_ADVANCE,
                inr("1300.01"),
                GuestRefundEligibility.remainingOriginalAdvanceReceipt(
                        inr("2000.00"), inr("500.00"), inr("200.00"), inr("9300.00")),
                inr("0.00")))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void originalAdvanceIsAlsoLimitedByFolioWideUnappliedBalance() {
        assertThat(GuestRefundEligibility.remainingOriginalAdvanceReceipt(
                inr("5000.00"), inr("0.00"), inr("0.00"), inr("750.00")))
                .isEqualByComparingTo("750.00");
        assertThatThrownBy(() -> GuestRefundEligibility.remainingOriginalAdvanceReceipt(
                inr("500.00"), inr("400.00"), inr("150.00"), inr("1500.00")))
                .isInstanceOf(BusinessValidationException.class);
    }

    @Test
    void arRefundRequiresBothOriginalCollectionAndApprovedCredit() {
        assertThat(GuestRefundEligibility.remainingOriginalArCollection(
                inr("300.00"), inr("100.00"), inr("1000.00")))
                .isEqualByComparingTo("200.00");
        assertThat(GuestRefundEligibility.remainingOriginalArCollection(
                inr("3000.00"), inr("100.00"), inr("250.00")))
                .isEqualByComparingTo("250.00");
        assertThat(GuestRefundEligibility.remainingOriginalArCollection(
                inr("3000.00"), inr("0.00"), inr("0.00")))
                .isEqualByComparingTo("0.00");
        assertThatThrownBy(() -> GuestRefundEligibility.remainingOriginalArCollection(
                inr("100.00"), inr("100.01"), inr("1000.00")))
                .isInstanceOf(BusinessValidationException.class);
    }
}
