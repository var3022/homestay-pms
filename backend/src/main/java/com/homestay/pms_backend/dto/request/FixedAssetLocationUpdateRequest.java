package com.homestay.pms_backend.dto.request;

import com.homestay.pms_backend.enums.FixedAssetOperationalStatus;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.UUID;

@Getter
@Setter
@NoArgsConstructor
public class FixedAssetLocationUpdateRequest {
    private String assetName;
    private String description;
    private UUID roomId;
    private String locationLabel;
    private FixedAssetOperationalStatus operationalStatus;
}
