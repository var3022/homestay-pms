package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.FolioLineCreateRequest;
import com.homestay.pms_backend.dto.response.FolioLineResponse;
import com.homestay.pms_backend.dto.response.FolioResponse;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.GuestFolioAuditEvent;
import com.homestay.pms_backend.entity.GuestFolioLine;
import com.homestay.pms_backend.entity.GuestPropertyAssociation;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.enums.FolioAuditAction;
import com.homestay.pms_backend.enums.FolioLineStatus;
import com.homestay.pms_backend.enums.FolioLineType;
import com.homestay.pms_backend.enums.FolioStatus;
import com.homestay.pms_backend.enums.GuestAssociationSource;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.FolioMapper;
import com.homestay.pms_backend.repository.GuestFolioAuditEventRepository;
import com.homestay.pms_backend.repository.GuestFolioLineRepository;
import com.homestay.pms_backend.repository.GuestFolioRepository;
import com.homestay.pms_backend.repository.GuestPropertyAssociationRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.service.FolioService;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FolioServiceImpl implements FolioService {

    private static final Logger log = LoggerFactory.getLogger(FolioServiceImpl.class);

    private final GuestFolioRepository guestFolioRepository;
    private final GuestFolioLineRepository guestFolioLineRepository;
    private final GuestFolioAuditEventRepository guestFolioAuditEventRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationRoomRepository reservationRoomRepository;
    private final PropertyRepository propertyRepository;
    private final GuestPropertyAssociationRepository guestPropertyAssociationRepository;
    private final StaffAuthorizationService staffAuthorizationService;
    private final FolioMapper folioMapper;

    @Override
    @Transactional
    public FolioResponse getOrCreateFolioForReservation(UUID reservationId) {
        Reservation reservation = reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + reservationId));

        if (reservation.getStatus() == ReservationStatus.CANCELLED) {
            throw new BusinessValidationException("Cannot create folio for cancelled reservation: " + reservationId);
        }

        // Check if folio already exists (Idempotent Get-or-Create)
        Optional<GuestFolio> existingFolio = guestFolioRepository.findByPropertyIdAndReservationId(
                reservation.getPropertyId(), reservation.getId()
        );

        if (existingFolio.isPresent()) {
            GuestFolio folio = existingFolio.get();
            List<GuestFolioLine> lines = guestFolioLineRepository
                    .findByPropertyIdAndFolioIdOrderByLineNumberAsc(folio.getPropertyId(), folio.getId());
            BigDecimal accommodationSubtotal = calculateCurrentAccommodationSubtotal(reservation.getId());
            return folioMapper.toResponse(folio, lines, accommodationSubtotal);
        }

        // Generate property-prefixed operational folio number
        Property property = propertyRepository.findById(reservation.getPropertyId())
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + reservation.getPropertyId()));

        Long seq = guestFolioRepository.getNextFolioSequenceValue();
        String folioNumber = "FOL-" + property.getCode() + "-" + seq;

        String actor = resolveCurrentActor();

        // Ensure GuestPropertyAssociation exists to satisfy foreign key fk_guest_folios_guest_property
        ensureGuestPropertyAssociation(reservation.getPrimaryGuestId(), property);

        GuestFolio folio = new GuestFolio();
        folio.setPropertyId(property.getId());
        folio.setReservationId(reservation.getId());
        folio.setGuestId(reservation.getPrimaryGuestId());
        folio.setFolioNumber(folioNumber);
        folio.setStatus(FolioStatus.OPEN);
        folio.setCurrency("INR");
        folio.setEstimatedCharges(BigDecimal.ZERO.setScale(2));
        folio.setPostedCharges(BigDecimal.ZERO.setScale(2));
        folio.setPostedPayments(BigDecimal.ZERO.setScale(2));
        folio.setPostedBalance(BigDecimal.ZERO.setScale(2));
        folio.setOpenedAt(Instant.now());
        folio.setCreatedBy(actor);
        folio.setUpdatedBy(actor);

        GuestFolio savedFolio = guestFolioRepository.save(folio);

        // Record audit event
        String auditPayload = String.format("{\"folioNumber\":\"%s\",\"reservationId\":\"%s\",\"guestId\":\"%s\"}",
                folioNumber, reservation.getId(), reservation.getPrimaryGuestId());
        guestFolioAuditEventRepository.save(new GuestFolioAuditEvent(
                property.getId(), savedFolio.getId(), actor, FolioAuditAction.FOLIO_CREATED, auditPayload
        ));

        BigDecimal accommodationSubtotal = calculateCurrentAccommodationSubtotal(reservation.getId());
        return folioMapper.toResponse(savedFolio, List.of(), accommodationSubtotal);
    }

    @Override
    @Transactional(readOnly = true)
    public FolioResponse getFolioByReservationId(UUID reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + reservationId));

        GuestFolio folio = guestFolioRepository.findByPropertyIdAndReservationId(
                reservation.getPropertyId(), reservation.getId()
        ).orElseThrow(() -> new ResourceNotFoundException("Folio not found for reservation: " + reservationId));

        List<GuestFolioLine> lines = guestFolioLineRepository
                .findByPropertyIdAndFolioIdOrderByLineNumberAsc(folio.getPropertyId(), folio.getId());
        BigDecimal accommodationSubtotal = calculateCurrentAccommodationSubtotal(reservation.getId());
        return folioMapper.toResponse(folio, lines, accommodationSubtotal);
    }

    @Override
    @Transactional(readOnly = true)
    public FolioResponse getFolioById(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        List<GuestFolioLine> lines = guestFolioLineRepository
                .findByPropertyIdAndFolioIdOrderByLineNumberAsc(folio.getPropertyId(), folio.getId());
        BigDecimal accommodationSubtotal = calculateCurrentAccommodationSubtotal(folio.getReservationId());
        return folioMapper.toResponse(folio, lines, accommodationSubtotal);
    }

    @Override
    @Transactional
    public FolioLineResponse addFolioLine(UUID folioId, FolioLineCreateRequest request) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (folio.getStatus() != FolioStatus.OPEN) {
            throw new BusinessValidationException("Cannot add charges to folio with status: " + folio.getStatus());
        }

        if (request.getLineType() == FolioLineType.ROOM_CHARGE) {
            throw new BusinessValidationException("Manual room charge lines cannot be created directly; accommodation charges are governed by reservation rooms");
        }

        FolioLineStatus lineStatus = request.getStatus() != null ? request.getStatus() : FolioLineStatus.DRAFT;
        if (lineStatus == FolioLineStatus.CANCELLED) {
            throw new BusinessValidationException("Cannot create folio line directly in CANCELLED status");
        }

        if (request.getUnitPrice().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessValidationException("Unit price must be non-negative");
        }
        if (request.getQuantity() < 1) {
            throw new BusinessValidationException("Quantity must be at least 1");
        }

        // Validate reservation room if provided
        if (request.getReservationRoomId() != null) {
            ReservationRoom room = reservationRoomRepository.findById(request.getReservationRoomId())
                    .orElseThrow(() -> new ResourceNotFoundException("Reservation room not found with id: " + request.getReservationRoomId()));

            if (!room.getReservationId().equals(folio.getReservationId())) {
                throw new BusinessValidationException("Reservation room " + request.getReservationRoomId() +
                        " does not belong to folio reservation " + folio.getReservationId());
            }
        }

        BigDecimal amount = request.getUnitPrice()
                .multiply(BigDecimal.valueOf(request.getQuantity()))
                .setScale(2, RoundingMode.HALF_UP);

        int nextLineNumber = guestFolioLineRepository.findMaxLineNumberByFolioId(folio.getId()) + 1;
        String actor = resolveCurrentActor();

        GuestFolioLine line = new GuestFolioLine();
        line.setPropertyId(folio.getPropertyId());
        line.setFolioId(folio.getId());
        line.setReservationRoomId(request.getReservationRoomId());
        line.setLineNumber(nextLineNumber);
        line.setLineType(request.getLineType());
        line.setStatus(lineStatus);
        line.setChargeDate(request.getChargeDate());
        line.setDescription(request.getDescription().trim());
        line.setUnitPrice(request.getUnitPrice().setScale(2, RoundingMode.HALF_UP));
        line.setQuantity(request.getQuantity());
        line.setAmount(amount);
        line.setCreatedBy(actor);
        line.setUpdatedBy(actor);

        GuestFolioLine savedLine = guestFolioLineRepository.save(line);

        // Update estimated charges on folio
        recalculateEstimatedCharges(folio);

        // Record audit event
        String auditPayload = String.format("{\"lineId\":\"%s\",\"lineNumber\":%d,\"lineType\":\"%s\",\"status\":\"%s\",\"amount\":%s}",
                savedLine.getId(), nextLineNumber, savedLine.getLineType(), savedLine.getStatus(), amount);
        guestFolioAuditEventRepository.save(new GuestFolioAuditEvent(
                folio.getPropertyId(), folio.getId(), actor, FolioAuditAction.FOLIO_LINE_CREATED, auditPayload
        ));

        return folioMapper.toLineResponse(savedLine);
    }

    @Override
    @Transactional
    public FolioLineResponse cancelFolioLine(UUID folioId, UUID lineId, String reason) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        GuestFolioLine line = guestFolioLineRepository.findById(lineId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio line not found with id: " + lineId));

        if (!line.getFolioId().equals(folio.getId())) {
            throw new BusinessValidationException("Folio line " + lineId + " does not belong to folio " + folioId);
        }

        if (line.getStatus() == FolioLineStatus.CANCELLED) {
            throw new BusinessValidationException("Folio line is already cancelled");
        }

        line.setStatus(FolioLineStatus.CANCELLED);
        String actor = resolveCurrentActor();
        line.setUpdatedBy(actor);
        GuestFolioLine updatedLine = guestFolioLineRepository.save(line);

        // Recalculate estimated charges on folio
        recalculateEstimatedCharges(folio);

        // Record audit event
        String safeReason = reason != null ? reason.replace("\"", "\\\"") : "";
        String auditPayload = String.format("{\"lineId\":\"%s\",\"lineNumber\":%d,\"reason\":\"%s\"}",
                line.getId(), line.getLineNumber(), safeReason);
        guestFolioAuditEventRepository.save(new GuestFolioAuditEvent(
                folio.getPropertyId(), folio.getId(), actor, FolioAuditAction.FOLIO_LINE_CANCELLED, auditPayload
        ));

        return folioMapper.toLineResponse(updatedLine);
    }

    private void recalculateEstimatedCharges(GuestFolio folio) {
        List<GuestFolioLine> lines = guestFolioLineRepository.findByFolioIdOrderByLineNumberAsc(folio.getId());
        BigDecimal totalEstimated = lines.stream()
                .filter(l -> l.getStatus() != FolioLineStatus.CANCELLED)
                .map(GuestFolioLine::getAmount)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);

        folio.setEstimatedCharges(totalEstimated);
        folio.setUpdatedBy(resolveCurrentActor());
        guestFolioRepository.save(folio);
    }

    private BigDecimal calculateCurrentAccommodationSubtotal(UUID reservationId) {
        List<ReservationRoom> rooms = reservationRoomRepository.findByReservationId(reservationId);
        return rooms.stream()
                .map(r -> r.getSubtotal() != null ? r.getSubtotal() : BigDecimal.ZERO)
                .reduce(BigDecimal.ZERO, BigDecimal::add)
                .setScale(2, RoundingMode.HALF_UP);
    }

    private void ensureGuestPropertyAssociation(UUID guestId, Property property) {
        guestPropertyAssociationRepository.insertAssociationIdempotent(
                guestId, property.getId(), GuestAssociationSource.RESERVATION.name()
        );
    }

    private String resolveCurrentActor() {
        return staffAuthorizationService.getCurrentPrincipal()
                .map(p -> p.staffUserId() != null ? p.staffUserId().toString() : p.email())
                .orElse("SYSTEM");
    }
}
