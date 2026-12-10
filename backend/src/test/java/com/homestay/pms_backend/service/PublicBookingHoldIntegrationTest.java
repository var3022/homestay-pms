package com.homestay.pms_backend.service;

import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.PublicBookingHold;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.PublicBookingHoldRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.service.RoomService;
import com.homestay.pms_backend.controller.PublicAvailabilityController;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
    "public.booking.holds-enabled=true",
    "public.booking.availability-enabled=true",
    "public.booking.property-code=HOLD_CI_PUBLIC",
    "public.booking.quote-signing-secret=test-only-disposable-ci-booking-key-2026-strong",
    "auth.jwt.enforcement.enabled=true",
    "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
class PublicBookingHoldIntegrationTest {
    @Autowired private PublicBookingHoldService service;
    @Autowired private PublicBookingQuoteSigner signer;
    @Autowired private PublicBookingHoldRepository holds;
    @Autowired private PropertyRepository properties;
    @Autowired private RoomTypeRepository types;
    @Autowired private RoomRepository rooms;
    @Autowired private RoomService roomService;
    @Autowired private PublicAvailabilityController availability;
    @Autowired private Environment environment;

    private UUID propertyId;
    private UUID typeId;
    private UUID roomId;
    private LocalDate checkIn;
    private LocalDate checkOut;

    @BeforeEach
    void setup() {
        Property property = new Property();
        property.setCode("HOLD_CI_PUBLIC");
        property.setName("Disposable Hold Property");
        property.setAddressLine1("CI Street");
        property.setCity("Test City");
        property.setState("Tamil Nadu");
        property.setCountry("India");
        property.setTimezone("Asia/Kolkata");
        property.setActive(true);
        propertyId = properties.saveAndFlush(property).getId();

        RoomType type = new RoomType();
        type.setPropertyId(propertyId);
        type.setCode("TEST_HOLD");
        type.setName("Hold Test Category");
        type.setCategory(RoomTypeCategory.PRIVATE_ROOM);
        type.setBaseOccupancy(2);
        type.setMaxOccupancy(2);
        type.setActive(true);
        typeId = types.saveAndFlush(type).getId();

        Room room = new Room();
        room.setPropertyId(propertyId);
        room.setRoomTypeId(typeId);
        room.setRoomNumber("CI-HOLD-1");
        room.setBaseOccupancy(2);
        room.setMaxOccupancy(2);
        room.setStatus(RoomStatus.AVAILABLE);
        room.setHousekeepingStatus(HousekeepingStatus.CLEAN);
        room.setActive(true);
        roomId = rooms.saveAndFlush(room).getId();
        checkIn = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(4);
        checkOut = checkIn.plusDays(2);
    }

    private String quote(UUID quoteId, Instant expiresAt) {
        return signer.sign(new PublicBookingQuoteSigner.Quote(
                quoteId, propertyId, typeId, checkIn, checkOut, 1, 2, "ROOM_ONLY",
                PublicBookingPaymentAmounts.Selection.ADVANCE,
                new BigDecimal("2000.00"), new BigDecimal("600.00"),
                new BigDecimal("1400.00"), expiresAt));
    }

    @AfterEach
    void cleanup() {
        if (propertyId != null) {
            // pms_app intentionally has no DELETE on holds. Only the disposable
            // test admin cleans the synthetic fixture; do not widen runtime GRANT.
            DriverManagerDataSource admin = new DriverManagerDataSource();
            admin.setDriverClassName("org.postgresql.Driver");
            admin.setUrl(environment.getRequiredProperty("TEST_FLYWAY_URL"));
            admin.setUsername("pms_admin");
            admin.setPassword(environment.getRequiredProperty("TEST_FLYWAY_PASSWORD"));
            new JdbcTemplate(admin).update(
                    "DELETE FROM public_booking_holds WHERE property_id = ?", propertyId);
            rooms.deleteAll(rooms.findByPropertyId(propertyId));
            types.deleteAll(types.findByPropertyId(propertyId));
            properties.deleteById(propertyId);
        }
    }

    @Test
    void holdBlocksLastRoomAndRetryIsIdempotent() {
        String firstQuote = quote(UUID.randomUUID(), Instant.now().plusSeconds(600));
        PublicBookingHold hold = service.hold(firstQuote, propertyId);
        assertThat(hold.getStatus()).isEqualTo(PublicBookingHold.Status.ACTIVE);
        assertThat(service.hold(firstQuote, propertyId).getId()).isEqualTo(hold.getId());
        String secondQuote = quote(UUID.randomUUID(), Instant.now().plusSeconds(600));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> service.hold(secondQuote, propertyId))
                .isInstanceOf(com.homestay.pms_backend.exception.BusinessValidationException.class);
        assertThat(holds.findActiveDemandIntervals(propertyId, typeId, Instant.now())).hasSize(1);
        service.release(firstQuote, propertyId);
        assertThat(holds.findActiveDemandIntervals(propertyId, typeId, Instant.now())).isEmpty();
        assertThat(service.hold(secondQuote, propertyId).getQuoteId())
                .isNotEqualTo(hold.getQuoteId());
    }


    @Test
    void guestHoldBlocksCapacityReductionAndPublicAvailability() {
        assertThat(availability.getAvailability(checkIn, checkOut)
                .getBody().rooms().get(0).availableUnits()).isEqualTo(1);
        String token = quote(UUID.randomUUID(), Instant.now().plusSeconds(600));
        service.hold(token, propertyId);
        assertThat(availability.getAvailability(checkIn, checkOut)
                .getBody().rooms().get(0).availableUnits()).isZero();

        org.assertj.core.api.Assertions.assertThatThrownBy(
                () -> roomService.deactivateRoom(roomId))
                .isInstanceOf(com.homestay.pms_backend.exception.BusinessValidationException.class);
        service.release(token, propertyId);
        assertThat(availability.getAvailability(checkIn, checkOut)
                .getBody().rooms().get(0).availableUnits()).isEqualTo(1);
        roomService.deactivateRoom(roomId);
    }

    @Test
    void twoSimultaneousCustomersCannotBothHoldLastRoom() throws Exception {
        String a = quote(UUID.randomUUID(), Instant.now().plusSeconds(600));
        String b = quote(UUID.randomUUID(), Instant.now().plusSeconds(600));
        CyclicBarrier barrier = new CyclicBarrier(2);
        try (var pool = Executors.newFixedThreadPool(2)) {
            var first = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try { service.hold(a, propertyId); return true; }
                catch (com.homestay.pms_backend.exception.BusinessValidationException ex) { return false; }
            });
            var second = pool.submit(() -> {
                barrier.await(10, TimeUnit.SECONDS);
                try { service.hold(b, propertyId); return true; }
                catch (com.homestay.pms_backend.exception.BusinessValidationException ex) { return false; }
            });
            int successes = (first.get(15, TimeUnit.SECONDS) ? 1 : 0)
                    + (second.get(15, TimeUnit.SECONDS) ? 1 : 0);
            assertThat(successes).isEqualTo(1);
        }
        assertThat(holds.findActiveDemandIntervals(propertyId, typeId, Instant.now())).hasSize(1);
    }
}
