package com.homestay.pms_backend.controller;

import com.homestay.pms_backend.service.channel.ChannelInventoryCalculator;
import com.homestay.pms_backend.service.channel.ChannelInventoryPreviewService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Read-only channel manager foundation. No OTA connection is made and nothing
 * can change on a third-party platform from this endpoint.
 */
@RestController
@RequestMapping("/api/v1/properties/{propertyId}/channel-manager")
public class ChannelInventoryPreviewController {
    private final ChannelInventoryPreviewService service;

    public ChannelInventoryPreviewController(ChannelInventoryPreviewService service) {
        this.service = service;
    }

    @GetMapping("/inventory-preview")
    public ResponseEntity<ChannelInventoryCalculator.Preview> preview(
            @PathVariable UUID propertyId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate
    ) {
        return ResponseEntity.ok(service.preview(propertyId, startDate, endDate));
    }
}
