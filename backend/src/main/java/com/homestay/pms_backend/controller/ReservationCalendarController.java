package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.dto.ReservationCalendarResponse;
import com.homestay.pms_backend.service.ReservationCalendarService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/properties/{propertyId}/reservation-calendar")
public class ReservationCalendarController {

    private final ReservationCalendarService reservationCalendarService;

    public ReservationCalendarController(ReservationCalendarService reservationCalendarService) {
        this.reservationCalendarService = reservationCalendarService;
    }

    @GetMapping
    public ResponseEntity<ReservationCalendarResponse> getReservationCalendar(
            @PathVariable UUID propertyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate
    ) {
        return ResponseEntity.ok(reservationCalendarService.getCalendar(propertyId, startDate, endDate));
    }
}
