package com.homestay.pms_backend.mapper;

import com.homestay.pms_backend.dto.response.FolioLineResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.GuestFolioLine;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

@Component
public class FolioMapper {

    public FolioResponse toResponse(GuestFolio folio, List<GuestFolioLine> lines, BigDecimal currentAccommodationSubtotal) {
        if (folio == null) {
            return null;
        }

        FolioResponse response = new FolioResponse();
        response.setId(folio.getId());
        response.setFolioNumber(folio.getFolioNumber());
        response.setPropertyId(folio.getPropertyId());
        response.setReservationId(folio.getReservationId());
        response.setGuestId(folio.getGuestId());
        response.setStatus(folio.getStatus());
        response.setCurrency(folio.getCurrency());

        response.setCurrentAccommodationSubtotal(
                currentAccommodationSubtotal != null ? currentAccommodationSubtotal : BigDecimal.ZERO.setScale(2)
        );
        response.setEstimatedCharges(
                folio.getEstimatedCharges() != null ? folio.getEstimatedCharges() : BigDecimal.ZERO.setScale(2)
        );
        response.setPostedCharges(
                folio.getPostedCharges() != null ? folio.getPostedCharges() : BigDecimal.ZERO.setScale(2)
        );
        response.setPostedPayments(
                folio.getPostedPayments() != null ? folio.getPostedPayments() : BigDecimal.ZERO.setScale(2)
        );
        response.setPostedBalance(
                folio.getPostedBalance() != null ? folio.getPostedBalance() : BigDecimal.ZERO.setScale(2)
        );

        if (lines != null) {
            response.setLines(lines.stream().map(this::toLineResponse).collect(Collectors.toList()));
        } else {
            response.setLines(Collections.emptyList());
        }

        response.setOpenedAt(folio.getOpenedAt());
        response.setClosedAt(folio.getClosedAt());
        response.setCreatedAt(folio.getCreatedAt());
        response.setCreatedBy(folio.getCreatedBy());
        response.setUpdatedAt(folio.getUpdatedAt());
        response.setUpdatedBy(folio.getUpdatedBy());

        return response;
    }

    public FolioLineResponse toLineResponse(GuestFolioLine line) {
        if (line == null) {
            return null;
        }

        FolioLineResponse response = new FolioLineResponse();
        response.setId(line.getId());
        response.setFolioId(line.getFolioId());
        response.setPropertyId(line.getPropertyId());
        response.setReservationRoomId(line.getReservationRoomId());
        response.setLineNumber(line.getLineNumber());
        response.setLineType(line.getLineType());
        response.setStatus(line.getStatus());
        response.setChargeDate(line.getChargeDate());
        response.setDescription(line.getDescription());
        response.setUnitPrice(line.getUnitPrice());
        response.setQuantity(line.getQuantity());
        response.setAmount(line.getAmount());
        response.setCreatedAt(line.getCreatedAt());
        response.setCreatedBy(line.getCreatedBy());
        response.setUpdatedAt(line.getUpdatedAt());
        response.setUpdatedBy(line.getUpdatedBy());

        return response;
    }
}
