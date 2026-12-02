package com.homestay.pms_backend.service;

import com.homestay.pms_backend.dto.ReservationCalendarResponse;

import java.time.LocalDate;
import java.util.UUID;

public interface ReservationCalendarService {

    ReservationCalendarResponse getCalendar(UUID propertyId, LocalDate startDate, LocalDate endDate);
}
