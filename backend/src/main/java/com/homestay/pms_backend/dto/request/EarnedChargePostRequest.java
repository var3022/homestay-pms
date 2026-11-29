package com.homestay.pms_backend.dto.request;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
public class EarnedChargePostRequest {

    /**
     * Optional target service date.
     * If specified, only this specific completed room-night is posted.
     * If omitted, all eligible completed unposted room-nights up to property date - 1 are posted.
     */
    private LocalDate serviceDate;
}
