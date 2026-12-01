package com.homestay.pms_backend.dto.request;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
public class PropertyOwnerCreateRequest {

    private String ownerName;
    private String contactEmail;
    private String contactPhone;
}
