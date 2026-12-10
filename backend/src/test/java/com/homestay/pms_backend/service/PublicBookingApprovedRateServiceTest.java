package com.homestay.pms_backend.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PublicBookingApprovedRateServiceTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final PublicBookingApprovedRateService service =
            new PublicBookingApprovedRateService(jdbc);
    private final UUID property = UUID.randomUUID();
    private final UUID room = UUID.randomUUID();

    @Test
    void rejectsInvalidInputsBeforeDatabaseAccess() {
        assertThatThrownBy(() -> service.priceApprovedStay(
                property, room, "ROOM_ONLY", LocalDate.of(2027,1,3),
                LocalDate.of(2027,1,3), 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.priceApprovedStay(
                property, room, "ROOM; DROP TABLE", LocalDate.of(2027,1,3),
                LocalDate.of(2027,1,4), 2, 1))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc);
    }

    @Test
    void requiresApprovedTariffForEveryNight() {
        when(jdbc.query(anyString(), any(org.springframework.jdbc.core.RowMapper.class),
                any(Object[].class))).thenReturn(List.of());
        assertThatThrownBy(() -> service.priceApprovedStay(
                property, room, "ROOM_ONLY", LocalDate.of(2027,1,3),
                LocalDate.of(2027,1,5), 2, 1))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("missing");
    }
}
