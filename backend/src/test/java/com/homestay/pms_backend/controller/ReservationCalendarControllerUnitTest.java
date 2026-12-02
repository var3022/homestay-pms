package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.ReservationCalendarResponse;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.security.authorization.ReservationAuthorizationGuard;
import com.homestay.pms_backend.service.ReservationCalendarService;
import com.homestay.pms_backend.serviceimpl.ReservationCalendarServiceImpl;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("ReservationCalendarController and Service Unit Tests")
class ReservationCalendarControllerUnitTest {

    @Mock
    private ReservationCalendarService reservationCalendarService;

    @InjectMocks
    private ReservationCalendarController controller;

    @Mock
    private ReservationAuthorizationGuard authorizationGuard;

    @Mock
    private PropertyRepository propertyRepository;

    @Mock
    private JdbcTemplate jdbcTemplate;

    private final UUID propertyId = UUID.randomUUID();

    @Test
    @DisplayName("GET /api/v1/properties/{propertyId}/reservation-calendar delegates to service and returns 200")
    void getReservationCalendar_returns200() {
        LocalDate start = LocalDate.of(2026, 5, 1);
        LocalDate end = LocalDate.of(2026, 5, 7);
        ReservationCalendarResponse expected = new ReservationCalendarResponse(
                propertyId,
                start,
                end,
                LocalDate.of(2026, 5, 1),
                "Asia/Kolkata",
                List.of(),
                List.of()
        );
        when(reservationCalendarService.getCalendar(propertyId, start, end)).thenReturn(expected);

        ResponseEntity<ReservationCalendarResponse> response =
                controller.getReservationCalendar(propertyId, start, end);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo(expected);
        verify(reservationCalendarService).getCalendar(propertyId, start, end);
    }

    @Test
    @DisplayName("Service rejects endDate before startDate before touching guard or DB")
    void service_rejectsInvertedRange() {
        ReservationCalendarServiceImpl service = new ReservationCalendarServiceImpl(
                authorizationGuard,
                propertyRepository,
                jdbcTemplate
        );

        assertThatThrownBy(() -> service.getCalendar(
                propertyId,
                LocalDate.of(2026, 5, 10),
                LocalDate.of(2026, 5, 9)
        ))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("endDate");

        verifyNoInteractions(authorizationGuard, propertyRepository, jdbcTemplate);
    }

    @Test
    @DisplayName("Service rejects range exceeding 62 inclusive days")
    void service_rejectsRangeOver62Days() {
        ReservationCalendarServiceImpl service = new ReservationCalendarServiceImpl(
                authorizationGuard,
                propertyRepository,
                jdbcTemplate
        );

        assertThatThrownBy(() -> service.getCalendar(
                propertyId,
                LocalDate.of(2026, 5, 1),
                LocalDate.of(2026, 7, 2) // 63 inclusive days
        ))
                .isInstanceOf(BusinessValidationException.class)
                .hasMessageContaining("62");

        verifyNoInteractions(authorizationGuard, propertyRepository, jdbcTemplate);
    }

    @Test
    @DisplayName("Service checks RESERVATION_READ authorization guard on valid 62-day range")
    void service_checksReservationReadGuard() {
        ReservationCalendarServiceImpl service = new ReservationCalendarServiceImpl(
                authorizationGuard,
                propertyRepository,
                jdbcTemplate
        );

        LocalDate start = LocalDate.of(2026, 5, 1);
        LocalDate end = LocalDate.of(2026, 7, 1); // 62 inclusive days

        assertThatThrownBy(() -> service.getCalendar(propertyId, start, end))
                .isNotInstanceOf(BusinessValidationException.class);

        verify(authorizationGuard).requirePropertyExistenceAndAccess(
                propertyId,
                StaffOperation.RESERVATION_READ
        );
    }
}
