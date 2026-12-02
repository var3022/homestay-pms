package com.homestay.pms_backend.dto.request;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDate;

@Getter
@Setter
@NoArgsConstructor
public class FixedAssetDepreciationCreateRequest {
    private LocalDate depreciationMonth;
    private LocalDate accountingDate;
}
