package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.test.IsolatedDatabaseTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.TestPropertySource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
    "public.booking.holds-enabled=true",
    "public.booking.quote-signing-secret=test-only-strong-signing-key-for-disposable-rate-test-2026",
    "public.booking.advance-percent=30"
})
class PublicBookingApprovedRateIntegrationTest {
    @Autowired private PublicBookingApprovedRateService rates;
    @Autowired private PublicBookingApprovedQuoteService quotes;
    @Autowired private PublicBookingCheckoutPreparationService checkouts;
    @Autowired private PublicBookingIdempotentCheckoutService idempotent;
    @Autowired private PublicBookingCheckoutCancellationService cancellation;
    @Autowired private PublicBookingHoldService holdService;
    @Autowired private RoomRepository rooms;
    @Autowired private PublicBookingQuoteSigner quoteSigner;
    @Autowired private PropertyRepository properties;
    @Autowired private RoomTypeRepository types;
    @Autowired private Environment env;
    @Autowired private JdbcTemplate appJdbc;

    private JdbcTemplate admin;
    private UUID property;
    private UUID roomType;

    @BeforeEach
    void setup() {
        DriverManagerDataSource datasource = new DriverManagerDataSource();
        datasource.setDriverClassName("org.postgresql.Driver");
        datasource.setUrl(env.getRequiredProperty("TEST_FLYWAY_URL"));
        datasource.setUsername("pms_admin");
        datasource.setPassword(env.getRequiredProperty("TEST_FLYWAY_PASSWORD"));
        admin = new JdbcTemplate(datasource);

        Property p = new Property();
        p.setCode("RATE_" + UUID.randomUUID().toString().substring(0, 8));
        p.setName("Disposable Approved Tariff Property");
        p.setAddressLine1("1 Test Street");
        p.setCity("Ooty");
        p.setState("Tamil Nadu");
        p.setCountry("India");
        p.setTimezone("Asia/Kolkata");
        p.setActive(true);
        property = properties.saveAndFlush(p).getId();

        RoomType type = new RoomType();
        type.setPropertyId(property);
        type.setCode("RATE_TEST");
        type.setName("Rate Test Room");
        type.setCategory(RoomTypeCategory.PRIVATE_ROOM);
        type.setBaseOccupancy(2);
        type.setMaxOccupancy(3);
        type.setActive(true);
        roomType = types.saveAndFlush(type).getId();
        Room physical = new Room();
        physical.setPropertyId(property);
        physical.setRoomTypeId(roomType);
        physical.setRoomNumber("RATES-01");
        physical.setBaseOccupancy(2);
        physical.setMaxOccupancy(3);
        physical.setActive(true);
        physical.setStatus(RoomStatus.AVAILABLE);
        physical.setHousekeepingStatus(HousekeepingStatus.CLEAN);
        rooms.saveAndFlush(physical);
    }

    private void approveNight(LocalDate night, String nightlyRate, String taxRate) {
        admin.update("""
            INSERT INTO public_booking_nightly_tariffs
            (property_id, room_type_id, package_code, stay_night,
             nightly_base_rate, extra_guest_nightly_rate, base_guests,
             max_guests, tax_percent, status, approved_by, approved_at,
             approval_reference)
            VALUES (?, ?, 'ROOM_ONLY', ?, ?, 200.00, 2, 3, ?,
                    'APPROVED', 'synthetic-approver', NOW(), 'CI-APPROVAL')
            """, property, roomType, night, new BigDecimal(nightlyRate),
                new BigDecimal(taxRate));
    }

    @AfterEach
    void cleanup() {
        if (property != null) {
            // The production trigger rightly forbids editing/deleting approved
            // tariffs. The isolated test owner temporarily disables it only
            // while deleting its own synthetic fixture rows; always restore it.
            admin.execute("ALTER TABLE public_booking_nightly_tariffs DISABLE TRIGGER trg_approved_booking_tariff_guard");
            try {
                admin.update("DELETE FROM public_booking_nightly_tariffs WHERE property_id = ?", property);
            } finally {
                admin.execute("ALTER TABLE public_booking_nightly_tariffs ENABLE TRIGGER trg_approved_booking_tariff_guard");
            }
            admin.update("DELETE FROM public_booking_checkout_sessions WHERE property_id = ?", property);
            admin.update("DELETE FROM public_booking_holds WHERE property_id = ?", property);
            rooms.deleteAll(rooms.findByPropertyId(property));
            types.deleteAll(types.findByPropertyId(property));
            properties.deleteById(property);
        }
    }

    @Test
    void mixedNightlyRatesAndTaxAreCalculatedServerSide() {
        LocalDate a = LocalDate.of(2027,1,3);
        approveNight(a, "1000.00", "5.000");
        approveNight(a.plusDays(1), "1500.00", "0.000");

        var result = rates.priceApprovedStay(property, roomType,
                "ROOM_ONLY", a, a.plusDays(2), 3, 1);

        assertThat(result.nights()).isEqualTo(2);
        assertThat(result.accommodation()).isEqualByComparingTo("2500.00");
        assertThat(result.extras()).isEqualByComparingTo("400.00");
        assertThat(result.tax()).isEqualByComparingTo("60.00");
        assertThat(result.total()).isEqualByComparingTo("2960.00");

        assertThatThrownBy(() -> appJdbc.update(
                "UPDATE public_booking_nightly_tariffs SET nightly_base_rate = 1 WHERE property_id = ?",
                property)).hasRootCauseMessage("ERROR: permission denied for table public_booking_nightly_tariffs");
    }


    @Test
    void mixedApprovedRatesProduceSignedThirtyPercentQuoteAgainstRealDatabase() {
        LocalDate in = LocalDate.of(2027,1,3);
        approveNight(in, "1000.00", "5.000");
        approveNight(in.plusDays(1), "1500.00", "0.000");
        var quote = quotes.prepare(property, roomType, "ROOM_ONLY",
                in, in.plusDays(2), 3, 1,
                PublicBookingPaymentAmounts.Selection.ADVANCE);
        var verified = quoteSigner.verify(quote.signedQuote(), property);
        assertThat(verified.total()).isEqualByComparingTo("2960.00");
        assertThat(verified.payableNow()).isEqualByComparingTo("888.00");
        assertThat(verified.balanceAfterCheckIn()).isEqualByComparingTo("2072.00");
        assertThat(verified.guests()).isEqualTo(3);
        assertThat(verified.packageCode()).isEqualTo("ROOM_ONLY");
        assertThat(quote.expiresAt()).isAfter(java.time.Instant.now());
    }

    @Test
    void approvedNightlyPricesAndThirtyPercentDepositAcquireSingleRoomAtomically() {
        LocalDate start = LocalDate.of(2027, 1, 3);
        approveNight(start, "1000.00", "5.000");
        approveNight(start.plusDays(1), "1500.00", "0.000");
        var checkout = checkouts.prepare(property, roomType, "ROOM_ONLY",
                start, start.plusDays(2), 3, 1,
                PublicBookingPaymentAmounts.Selection.ADVANCE);

        var verified = quoteSigner.verify(checkout.signedQuote(), property);
        assertThat(verified.total()).isEqualByComparingTo("2960.00");
        assertThat(checkout.payment().payableNow()).isEqualByComparingTo("888.00");
        assertThat(checkout.payment().payableAfterCheckIn()).isEqualByComparingTo("2072.00");
        assertThat(checkout.holdId()).isNotNull();

        // A new quote is not an idempotent replay. Last-room stock blocks it.
        assertThatThrownBy(() -> checkouts.prepare(property, roomType, "ROOM_ONLY",
                start, start.plusDays(2), 3, 1,
                PublicBookingPaymentAmounts.Selection.FULL))
                .isInstanceOf(com.homestay.pms_backend.exception.BusinessValidationException.class);
        holdService.release(checkout.signedQuote(), property);
        assertThat(checkouts.prepare(property, roomType, "ROOM_ONLY",
                start, start.plusDays(2), 3, 1,
                PublicBookingPaymentAmounts.Selection.FULL)
                .payment().payableNow()).isEqualByComparingTo("2960.00");
    }

    @Test
    void repeatedCheckoutKeyReturnsSameHoldAndOriginalThirtyPercentPrice() {
        LocalDate start = LocalDate.of(2027, 1, 3);
        approveNight(start, "1000.00", "5.000");
        approveNight(start.plusDays(1), "1500.00", "0.000");
        String key = "checkout-replay-test-key-2026";

        var first = idempotent.prepare(property, roomType, "ROOM_ONLY", start,
                start.plusDays(2), 3, 1,
                PublicBookingPaymentAmounts.Selection.ADVANCE, key);
        var replay = idempotent.prepare(property, roomType, "ROOM_ONLY", start,
                start.plusDays(2), 3, 1,
                PublicBookingPaymentAmounts.Selection.ADVANCE, key);
        assertThat(replay.holdId()).isEqualTo(first.holdId());
        assertThat(replay.signedQuote()).isEqualTo(first.signedQuote());
        assertThat(replay.payment().payableNow()).isEqualByComparingTo("888.00");
        assertThat(replay.payment().payableAfterCheckIn()).isEqualByComparingTo("2072.00");

        Integer sessionCount = appJdbc.queryForObject(
                "SELECT count(*) FROM public_booking_checkout_sessions WHERE property_id = ?",
                Integer.class, property);
        assertThat(sessionCount).isEqualTo(1);
        assertThatThrownBy(() -> idempotent.prepare(property, roomType,
                "ROOM_ONLY", start, start.plusDays(2), 3, 1,
                PublicBookingPaymentAmounts.Selection.FULL, key))
                .isInstanceOf(com.homestay.pms_backend.exception.BusinessValidationException.class)
                .hasMessageContaining("Idempotency");
        holdService.release(first.signedQuote(), property);
        assertThatThrownBy(() -> idempotent.prepare(property, roomType,
                "ROOM_ONLY", start, start.plusDays(2), 3, 1,
                PublicBookingPaymentAmounts.Selection.ADVANCE, key))
                .isInstanceOf(com.homestay.pms_backend.exception.BusinessValidationException.class)
                .hasMessageContaining("no longer active");
    }

    @Test
    void simultaneousRetriesWithSameKeyProduceOnlyOneHold() throws Exception {
        LocalDate start = LocalDate.of(2027, 1, 3);
        approveNight(start, "1290.00", "0.000");
        String key = "simultaneous-checkout-key-2026";
        var barrier = new java.util.concurrent.CyclicBarrier(2);
        try (var pool = java.util.concurrent.Executors.newFixedThreadPool(2)) {
            java.util.concurrent.Callable<PublicBookingCheckoutPreparationService.CheckoutPreparation> task =
                    () -> {
                        barrier.await(10, java.util.concurrent.TimeUnit.SECONDS);
                        return idempotent.prepare(property, roomType, "ROOM_ONLY",
                                start, start.plusDays(1), 2, 1,
                                PublicBookingPaymentAmounts.Selection.FULL, key);
                    };
            var a = pool.submit(task);
            var b = pool.submit(task);
            var first = a.get(25, java.util.concurrent.TimeUnit.SECONDS);
            var second = b.get(25, java.util.concurrent.TimeUnit.SECONDS);
            assertThat(second.holdId()).isEqualTo(first.holdId());
            assertThat(second.signedQuote()).isEqualTo(first.signedQuote());
        }
        assertThat(appJdbc.queryForObject(
                "SELECT count(*) FROM public_booking_checkout_sessions WHERE property_id = ?",
                Integer.class, property)).isEqualTo(1);
    }

    @Test
    void abandonCheckoutReleasesRoomAndNeverReactivatesSameSession() {
        LocalDate start = LocalDate.of(2027, 1, 3);
        approveNight(start, "1500.00", "0.000");
        String key = "cancel-idempotency-integration-2026";
        var checkout = idempotent.prepare(property, roomType, "ROOM_ONLY",
                start, start.plusDays(1), 2, 1,
                PublicBookingPaymentAmounts.Selection.FULL, key);

        assertThat(cancellation.cancel(property, key, checkout.signedQuote())).isTrue();
        assertThat(cancellation.cancel(property, key, checkout.signedQuote())).isFalse();
        assertThat(appJdbc.queryForObject(
                "SELECT status FROM public_booking_checkout_sessions WHERE property_id = ?",
                String.class, property)).isEqualTo("CANCELLED");
        assertThat(appJdbc.queryForObject(
                "SELECT status FROM public_booking_holds WHERE id = ?",
                String.class, checkout.holdId())).isEqualTo("RELEASED");
        assertThatThrownBy(() -> idempotent.prepare(property, roomType,
                "ROOM_ONLY", start, start.plusDays(1), 2, 1,
                PublicBookingPaymentAmounts.Selection.FULL, key))
                .isInstanceOf(com.homestay.pms_backend.exception.BusinessValidationException.class);
        var second = idempotent.prepare(property, roomType, "ROOM_ONLY",
                start, start.plusDays(1), 2, 1,
                PublicBookingPaymentAmounts.Selection.FULL, "replacement-cancel-key-2026");
        assertThat(second.holdId()).isNotEqualTo(checkout.holdId());
    }

    @Test
    void wrongCancellationKeyCannotReleaseAnotherCheckoutHold() {
        LocalDate start = LocalDate.of(2027, 1, 3);
        approveNight(start, "1500.00", "0.000");
        var first = idempotent.prepare(property, roomType, "ROOM_ONLY",
                start, start.plusDays(1), 2, 1,
                PublicBookingPaymentAmounts.Selection.FULL, "proper-cancellation-key-2026");
        assertThatThrownBy(() -> cancellation.cancel(property,
                "some-other-cancel-key-2026", first.signedQuote()))
                .isInstanceOf(com.homestay.pms_backend.exception.BusinessValidationException.class);
        assertThat(appJdbc.queryForObject("SELECT status FROM public_booking_holds WHERE id = ?",
                String.class, first.holdId())).isEqualTo("ACTIVE");
    }

    @Test
    void cannotPriceStayWithMissingNightOrCrossProperty() {
        LocalDate a = LocalDate.of(2027,1,3);
        approveNight(a, "1000.00", "0.000");
        assertThatThrownBy(() -> rates.priceApprovedStay(
                property, roomType, "ROOM_ONLY", a, a.plusDays(2), 2, 1))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> rates.priceApprovedStay(
                UUID.randomUUID(), roomType, "ROOM_ONLY", a, a.plusDays(1), 2, 1))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void cannotApproveSecondRateForSameNightOrRewriteApprovedHistory() {
        LocalDate a = LocalDate.of(2027,1,3);
        approveNight(a, "1290.00", "0.000");
        assertThatThrownBy(() -> approveNight(a, "1.00", "0.000"))
                .hasRootCauseInstanceOf(org.postgresql.util.PSQLException.class);
        assertThatThrownBy(() -> admin.update(
                "UPDATE public_booking_nightly_tariffs SET nightly_base_rate = 1 WHERE property_id = ?",
                property)).hasRootCauseInstanceOf(org.postgresql.util.PSQLException.class);
    }
}
