package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.enums.RoomTypeCategory;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.test.IsolatedDatabaseTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.is;

@IsolatedDatabaseTest
@TestPropertySource(properties = {
        "public.booking.availability-enabled=true",
        "public.booking.property-code=LV_CI_PUBLIC",
        "public.booking.advance-percent=30",
        "auth.jwt.enforcement.enabled=true",
        "TEST_AUTH_JWT_ENFORCEMENT_ENABLED=true"
})
class PublicAvailabilityHttpIntegrationTest {
    @Autowired private WebApplicationContext context;
    @Autowired private PropertyRepository properties;
    @Autowired private RoomTypeRepository types;
    @Autowired private RoomRepository rooms;

    private MockMvc mvc;
    private UUID propertyId;
    private UUID typeId;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context)
                .apply(SecurityMockMvcConfigurers.springSecurity()).build();

        Property property = new Property();
        property.setCode("LV_CI_PUBLIC");
        property.setName("Synthetic Public Availability Property");
        property.setAddressLine1("1 Synthetic Street");
        property.setCity("Coimbatore");
        property.setState("Tamil Nadu");
        property.setCountry("India");
        property.setTimezone("Asia/Kolkata");
        property.setActive(true);
        propertyId = properties.saveAndFlush(property).getId();

        RoomType type = new RoomType();
        type.setPropertyId(propertyId);
        type.setCode("STANDARD");
        type.setName("Standard Room");
        type.setCategory(RoomTypeCategory.PRIVATE_ROOM);
        type.setBaseOccupancy(2);
        type.setMaxOccupancy(2);
        type.setActive(true);
        typeId = types.saveAndFlush(type).getId();

        Room room = new Room();
        room.setPropertyId(propertyId);
        room.setRoomTypeId(typeId);
        room.setRoomNumber("CI-001");
        room.setBaseOccupancy(2);
        room.setMaxOccupancy(2);
        room.setStatus(RoomStatus.AVAILABLE);
        room.setHousekeepingStatus(HousekeepingStatus.CLEAN);
        room.setActive(true);
        rooms.saveAndFlush(room);
    }

    @AfterEach
    void tearDown() {
        if (propertyId != null) {
            rooms.deleteAll(rooms.findByPropertyId(propertyId));
            types.deleteAll(types.findByPropertyId(propertyId));
            properties.deleteById(propertyId);
        }
    }

    @Test
    void anonymousUserCanOnlyReadConfiguredPropertyAggregateInventory() throws Exception {
        LocalDate in = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
        LocalDate out = in.plusDays(2);
        mvc.perform(get("/api/v1/public/availability")
                        .param("checkIn", in.toString())
                        .param("checkOut", out.toString())
                        .param("propertyId", UUID.randomUUID().toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.rooms[0].code", is("STANDARD")))
                .andExpect(jsonPath("$.rooms[0].availableUnits", is(1)))
                .andExpect(jsonPath("$.instantBookingEnabled", is(false)))
                .andExpect(jsonPath("$.paymentTerms.paymentRequiredForConfirmation", is(true)))
                .andExpect(jsonPath("$.paymentTerms.advancePercent", is(100)))
                .andExpect(jsonPath("$", not(hasKey("propertyId"))))
                .andExpect(jsonPath("$", not(hasKey("reservations"))));

        // Public availability must NOT remove JWT enforcement from staff APIs.
        mvc.perform(get("/api/v1/reservations")).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymousAvailabilityDoesNotReturnPastDateInventory() throws Exception {
        LocalDate past = LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1);
        mvc.perform(get("/api/v1/public/availability")
                        .param("checkIn", past.toString())
                        .param("checkOut", past.plusDays(1).toString()))
                .andExpect(status().isBadRequest());
    }
}
