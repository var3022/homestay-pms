package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.RoomAssignmentCreateRequest;
import com.homestay.pms_backend.dto.request.RoomAssignmentReassignRequest;
import com.homestay.pms_backend.dto.response.RoomAssignmentResponse;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.entity.RoomAssignmentAuditEvent;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.RoomAssignmentMapper;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomAssignmentAuditEventRepository;
import com.homestay.pms_backend.repository.RoomAssignmentRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.security.AuthenticatedStaffPrincipal;
import com.homestay.pms_backend.security.authorization.RoomAssignmentAuthorizationGuard;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.security.authorization.StaffOperation;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
import com.homestay.pms_backend.service.RoomAssignmentService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class RoomAssignmentServiceImpl implements RoomAssignmentService {

    private final RoomAssignmentRepository roomAssignmentRepository;
    private final RoomAssignmentAuditEventRepository roomAssignmentAuditEventRepository;
    private final RoomAssignmentMapper roomAssignmentMapper;
    private final ReservationRoomRepository reservationRoomRepository;
    private final RoomRepository roomRepository;
    private final ReservationRepository reservationRepository;
    private final RoomAssignmentAuthorizationGuard authorizationGuard;
    private final IdempotencyService idempotencyService;
    private final IdempotencyFingerprintService idempotencyFingerprintService;
    private final StaffAuthorizationService staffAuthorizationService;
    private final EntityManager entityManager;

    @Override
    public RoomAssignmentResponse assignRoom(
            RoomAssignmentCreateRequest request) {

        authorizationGuard.validateAssignmentCreation(
                request.getReservationRoomId(),
                request.getRoomId()
        );

        UUID reservationId = reservationRoomRepository.findReservationIdById(
                request.getReservationRoomId()
        ).orElseThrow(() ->
                new ResourceNotFoundException(
                        "Reservation room not found with id: "
                                + request.getReservationRoomId()
                ));

        Reservation reservation =
                reservationRepository.findByIdForUpdate(
                        reservationId
                ).orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Reservation not found with id: "
                                        + reservationId
                        ));
        entityManager.refresh(reservation);

        ReservationRoom reservationRoom =
                reservationRoomRepository.findByIdForUpdate(
                        request.getReservationRoomId()
                ).orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Reservation room not found with id: "
                                        + request.getReservationRoomId()
                        ));
        entityManager.refresh(reservationRoom);

        if (reservation.getStatus() == ReservationStatus.CANCELLED) {
            throw new BusinessValidationException(
                    "Cannot assign a room to a cancelled reservation"
            );
        }

        if (reservation.getStatus() == ReservationStatus.CHECKED_OUT) {
            throw new BusinessValidationException(
                    "Cannot assign a room to a checked-out reservation"
            );
        }

        if (reservation.getStatus() == ReservationStatus.NO_SHOW) {
            throw new BusinessValidationException(
                    "Cannot assign a room to a no-show reservation"
            );
        }

        Room room =
                roomRepository.findByIdForUpdate(request.getRoomId())
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Room not found with id: "
                                                + request.getRoomId()
                                ));
        entityManager.refresh(room);

        if (!room.isActive()) {
            throw new BusinessValidationException(
                    "Room is inactive and cannot be assigned"
            );
        }

        if (room.getStatus() == RoomStatus.OUT_OF_SERVICE) {
            throw new BusinessValidationException(
                    "Room is out of service and cannot be assigned"
            );
        }

        if (!room.getPropertyId().equals(
                reservation.getPropertyId())) {

            throw new BusinessValidationException(
                    "Room does not belong to the reservation property"
            );
        }

        if (!room.getRoomTypeId().equals(
                reservationRoom.getRoomTypeId())) {

            throw new BusinessValidationException(
                    "Room does not belong to the reservation room type"
            );
        }

        LocalDate assignedFrom = request.getAssignedFrom();
        LocalDate assignedUntil = request.getAssignedUntil();

        if (!assignedUntil.isAfter(assignedFrom)) {
            throw new BusinessValidationException(
                    "Assigned until date must be after assigned from date"
            );
        }

        if (assignedFrom.isBefore(reservation.getCheckInDate())
                || assignedUntil.isAfter(reservation.getCheckOutDate())) {

            throw new BusinessValidationException(
                    "Room assignment dates must be within the reservation dates"
            );
        }

        int activeQuantity =
                reservationRoom.getQuantity()
                        - reservationRoom.getCancelledQuantity();

        if (activeQuantity <= 0) {
            throw new BusinessValidationException(
                    "Cannot assign a room to a fully cancelled reservation room"
            );
        }

        List<RoomAssignment> overlappingReservationAssignments =
                roomAssignmentRepository
                        .findByReservationRoomIdAndStatusAndAssignedFromLessThanAndAssignedUntilGreaterThan(
                                request.getReservationRoomId(),
                                RoomAssignmentStatus.ASSIGNED,
                                assignedUntil,
                                assignedFrom
                        );

        if (overlappingReservationAssignments.size()
                >= activeQuantity) {

            throw new BusinessValidationException(
                    "Reservation room already has the maximum number of room assignments for the requested dates"
            );
        }

        List<RoomAssignment> overlappingRoomAssignments =
                roomAssignmentRepository
                        .findByRoomIdAndStatusAndAssignedFromLessThanAndAssignedUntilGreaterThan(
                                request.getRoomId(),
                                RoomAssignmentStatus.ASSIGNED,
                                assignedUntil,
                                assignedFrom
                        );

        if (!overlappingRoomAssignments.isEmpty()) {
            throw new BusinessValidationException(
                    "Room is already assigned for the requested dates"
            );
        }

        RoomAssignment assignment =
                roomAssignmentMapper.toEntity(request);

        RoomAssignment savedAssignment =
                roomAssignmentRepository.saveAndFlush(assignment);

        return roomAssignmentMapper.toResponse(savedAssignment);
    }

    @Override
    @Transactional(readOnly = true)
    public RoomAssignmentResponse getRoomAssignmentById(UUID id) {

        authorizationGuard.requireAssignmentAccess(id, StaffOperation.RESERVATION_READ);

        RoomAssignment assignment =
                roomAssignmentRepository.findById(id)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Room assignment not found with id: "
                                                + id
                                ));

        return roomAssignmentMapper.toResponse(assignment);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoomAssignmentResponse>
    getAssignmentsByReservationRoomId(UUID reservationRoomId) {

        authorizationGuard.requireReservationRoomAccess(
                reservationRoomId,
                StaffOperation.RESERVATION_READ
        );

        if (!reservationRoomRepository.existsById(reservationRoomId)) {
            throw new ResourceNotFoundException(
                    "Reservation room not found with id: "
                            + reservationRoomId
            );
        }

        return roomAssignmentRepository
                .findByReservationRoomId(reservationRoomId)
                .stream()
                .map(roomAssignmentMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoomAssignmentResponse>
    getAssignmentsByRoomId(UUID roomId) {

        authorizationGuard.requireRoomAccess(
                roomId,
                StaffOperation.RESERVATION_READ
        );

        if (!roomRepository.existsById(roomId)) {
            throw new ResourceNotFoundException(
                    "Room not found with id: " + roomId
            );
        }

        return roomAssignmentRepository
                .findByRoomIdAndStatus(
                        roomId,
                        RoomAssignmentStatus.ASSIGNED
                )
                .stream()
                .map(roomAssignmentMapper::toResponse)
                .toList();
    }

    @Override
    public RoomAssignmentResponse releaseRoomAssignment(UUID id) {

        authorizationGuard.requireAssignmentAccess(id, StaffOperation.RESERVATION_MANAGE);

        RoomAssignmentStatus preLockStatus = roomAssignmentRepository.findStatusById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room assignment not found with id: " + id
                        ));

        if (preLockStatus == RoomAssignmentStatus.RELEASED) {
            throw new BusinessValidationException(
                    "Room assignment is already released"
            );
        }

        UUID reservationRoomId = roomAssignmentRepository.findReservationRoomIdById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room assignment not found with id: " + id
                        ));

        UUID reservationId = reservationRoomRepository.findReservationIdById(reservationRoomId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Reservation room not found with id: " + reservationRoomId
                        ));

        Reservation reservation =
                reservationRepository.findByIdForUpdate(reservationId)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Reservation not found with id: " + reservationId
                                ));
        entityManager.refresh(reservation);

        ReservationRoom reservationRoom =
                reservationRoomRepository.findByIdForUpdate(reservationRoomId)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Reservation room not found with id: "
                                                + reservationRoomId
                                ));
        entityManager.refresh(reservationRoom);

        RoomAssignmentStatus currentStatus = roomAssignmentRepository.findStatusById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room assignment not found with id: " + id
                        ));

        if (currentStatus == RoomAssignmentStatus.RELEASED) {
            throw new BusinessValidationException(
                    "Room assignment is already released"
            );
        }

        RoomAssignment assignment =
                roomAssignmentRepository.findById(id)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Room assignment not found with id: " + id
                                ));

        if (reservation.getStatus() == ReservationStatus.CHECKED_IN) {
            throw new BusinessValidationException(
                    "Cannot release room assignment for a checked-in reservation through the generic release endpoint. "
                            + "Room release must be performed during checkout or room reassignment."
            );
        }

        // Verify that releasing this assignment does not leave insufficient physical room coverage
        List<RoomAssignment> roomAssignments =
                roomAssignmentRepository.findByReservationRoomId(reservationRoom.getId());

        int requiredQuantity = reservationRoom.getQuantity() - reservationRoom.getCancelledQuantity();

        if (requiredQuantity > 0) {
            LocalDate start = assignment.getAssignedFrom();
            LocalDate end = assignment.getAssignedUntil();

            for (LocalDate date = start; date.isBefore(end); date = date.plusDays(1)) {
                final LocalDate checkDate = date;
                long activeCountOnDate = roomAssignments.stream()
                        .filter(a -> !a.getId().equals(assignment.getId()))
                        .filter(a -> a.getStatus() == RoomAssignmentStatus.ASSIGNED)
                        .filter(a -> !checkDate.isBefore(a.getAssignedFrom()) && checkDate.isBefore(a.getAssignedUntil()))
                        .count();

                if (activeCountOnDate < requiredQuantity) {
                    throw new BusinessValidationException(
                            "Cannot release room assignment because it would leave insufficient room coverage for date "
                                    + checkDate
                                    + ". Required: " + requiredQuantity + ", remaining: " + activeCountOnDate + ". "
                                    + "Assign a replacement room before releasing this assignment.");
                }
            }
        }

        assignment.setStatus(RoomAssignmentStatus.RELEASED);

        RoomAssignment savedAssignment =
                roomAssignmentRepository.saveAndFlush(assignment);

        return roomAssignmentMapper.toResponse(savedAssignment);
    }

    @Override
    public IdempotentResult<RoomAssignmentResponse> reassignRoomAssignmentIdempotent(
            UUID assignmentId,
            String idempotencyKey,
            RoomAssignmentReassignRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required for room assignment reassignment.");
        }
        String cleanKey = idempotencyKey.trim();
        if (cleanKey.length() > 128) {
            throw new BusinessValidationException("Invalid Idempotency-Key header: must be at most 128 characters.");
        }
        if (request == null || request.getNewRoomId() == null) {
            throw new BusinessValidationException("newRoomId must be provided");
        }

        UUID newRoomId = request.getNewRoomId();
        authorizationGuard.validateAssignmentReassignment(assignmentId, newRoomId);

        UUID reservationRoomId = roomAssignmentRepository.findReservationRoomIdById(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Room assignment not found with id: " + assignmentId));

        UUID reservationId = reservationRoomRepository.findReservationIdById(reservationRoomId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation room not found with id: " + reservationRoomId));

        Reservation preLockReservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + reservationId));
        UUID propertyId = preLockReservation.getPropertyId();

        String requestFingerprint = idempotencyFingerprintService.generateRoomAssignmentReassignmentFingerprint(
                propertyId, assignmentId, newRoomId
        );

        // STEP 1: Durable post-TTL idempotency lookup on committed audit history
        Optional<RoomAssignmentAuditEvent> preLockAudit =
                roomAssignmentAuditEventRepository.findByPropertyIdAndIdempotencyKey(propertyId, cleanKey);
        if (preLockAudit.isPresent()) {
            return resolveAuditReplay(preLockAudit.get(), requestFingerprint, cleanKey);
        }

        // STEP 2: V13 HTTP idempotency claim (concurrent IN_PROGRESS detection)
        UUID principalId = idempotencyService.resolvePrincipalId();
        ClaimOutcome claimOutcome = idempotencyService.claimKey(
                propertyId,
                IdempotencyOperation.REASSIGN_ROOM_ASSIGNMENT,
                principalId,
                cleanKey,
                requestFingerprint
        );
        if (claimOutcome instanceof ClaimOutcome.Replay replay) {
            RoomAssignment existingNew = roomAssignmentRepository.findById(replay.resourceId())
                    .orElseThrow(() -> new ResourceNotFoundException("Room assignment not found with id: " + replay.resourceId()));
            return new IdempotentResult<>(roomAssignmentMapper.toResponse(existingNew), true, cleanKey);
        }

        // STEP 3: Deterministic pessimistic lock order: Reservation -> ReservationRoom -> RoomAssignment -> Rooms (UUID-sorted)
        Reservation reservation = reservationRepository.findByIdForUpdate(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + reservationId));
        entityManager.refresh(reservation);

        ReservationRoom reservationRoom = reservationRoomRepository.findByIdForUpdate(reservationRoomId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation room not found with id: " + reservationRoomId));
        entityManager.refresh(reservationRoom);

        RoomAssignment originalAssignment = roomAssignmentRepository.findByIdForUpdate(assignmentId)
                .orElseThrow(() -> new ResourceNotFoundException("Room assignment not found with id: " + assignmentId));
        entityManager.refresh(originalAssignment);

        Optional<RoomAssignmentAuditEvent> postLockAudit =
                roomAssignmentAuditEventRepository.findByPropertyIdAndIdempotencyKey(propertyId, cleanKey);
        if (postLockAudit.isPresent()) {
            return resolveAuditReplay(postLockAudit.get(), requestFingerprint, cleanKey);
        }

        if (reservation.getStatus() != ReservationStatus.PENDING
                && reservation.getStatus() != ReservationStatus.CONFIRMED) {
            throw new BusinessValidationException(
                    "Cannot reassign physical room for reservation in status: " + reservation.getStatus()
                            + ". Only PENDING and CONFIRMED reservations can be reassigned."
            );
        }

        if (originalAssignment.getStatus() != RoomAssignmentStatus.ASSIGNED) {
            throw new BusinessValidationException("Room assignment is already released");
        }

        UUID oldRoomId = originalAssignment.getRoomId();
        if (oldRoomId.equals(newRoomId)) {
            throw new BusinessValidationException("Replacement room must be different from the currently assigned room");
        }

        // Lock both physical rooms in ascending UUID order to prevent opposite-direction deadlocks
        UUID firstRoomId = oldRoomId.compareTo(newRoomId) <= 0 ? oldRoomId : newRoomId;
        UUID secondRoomId = oldRoomId.compareTo(newRoomId) <= 0 ? newRoomId : oldRoomId;

        Room firstLocked = roomRepository.findByIdForUpdate(firstRoomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found with id: " + firstRoomId));
        entityManager.refresh(firstLocked);

        Room secondLocked = roomRepository.findByIdForUpdate(secondRoomId)
                .orElseThrow(() -> new ResourceNotFoundException("Room not found with id: " + secondRoomId));
        entityManager.refresh(secondLocked);

        Room newRoom = newRoomId.equals(firstRoomId) ? firstLocked : secondLocked;

        // STEP 4: Post-lock replacement room eligibility validation
        if (!newRoom.getPropertyId().equals(reservation.getPropertyId())) {
            throw new BusinessValidationException("Replacement room does not belong to the reservation property");
        }
        if (!newRoom.getRoomTypeId().equals(reservationRoom.getRoomTypeId())) {
            throw new BusinessValidationException("Replacement room does not belong to the reservation room type");
        }
        if (!newRoom.isActive()) {
            throw new BusinessValidationException("Replacement room is inactive and cannot be assigned");
        }
        if (newRoom.getStatus() == RoomStatus.OUT_OF_SERVICE) {
            throw new BusinessValidationException("Replacement room is out of service and cannot be assigned");
        }

        LocalDate assignedFrom = originalAssignment.getAssignedFrom();
        LocalDate assignedUntil = originalAssignment.getAssignedUntil();

        List<RoomAssignment> overlapping = roomAssignmentRepository
                .findByRoomIdAndStatusAndAssignedFromLessThanAndAssignedUntilGreaterThan(
                        newRoomId,
                        RoomAssignmentStatus.ASSIGNED,
                        assignedUntil,
                        assignedFrom
                );
        if (!overlapping.isEmpty()) {
            throw new BusinessValidationException("Replacement room is already assigned for the requested dates");
        }

        // STEP 5: Atomic release + flush + replacement insert + immutable audit + idempotency completion
        originalAssignment.setStatus(RoomAssignmentStatus.RELEASED);
        roomAssignmentRepository.saveAndFlush(originalAssignment);

        RoomAssignment replacement = new RoomAssignment();
        replacement.setReservationRoomId(originalAssignment.getReservationRoomId());
        replacement.setRoomId(newRoomId);
        replacement.setAssignedFrom(assignedFrom);
        replacement.setAssignedUntil(assignedUntil);
        replacement.setStatus(RoomAssignmentStatus.ASSIGNED);

        RoomAssignment savedReplacement = roomAssignmentRepository.saveAndFlush(replacement);

        UUID staffUserId = null;
        String staffLabel = "SYSTEM";
        if (staffAuthorizationService != null) {
            Optional<AuthenticatedStaffPrincipal> principalOpt = staffAuthorizationService.getCurrentPrincipal();
            if (principalOpt.isPresent()) {
                AuthenticatedStaffPrincipal p = principalOpt.get();
                staffUserId = p.staffUserId();
                if (p.email() != null && !p.email().isBlank()) {
                    staffLabel = p.email().trim();
                } else if (p.staffUserId() != null) {
                    staffLabel = p.staffUserId().toString();
                }
            }
        }

        RoomAssignmentAuditEvent auditEvent = new RoomAssignmentAuditEvent();
        auditEvent.setPropertyId(propertyId);
        auditEvent.setReservationId(reservation.getId());
        auditEvent.setReservationRoomId(reservationRoom.getId());
        auditEvent.setOldAssignmentId(originalAssignment.getId());
        auditEvent.setNewAssignmentId(savedReplacement.getId());
        auditEvent.setOldRoomId(oldRoomId);
        auditEvent.setNewRoomId(newRoomId);
        auditEvent.setAssignedFrom(assignedFrom);
        auditEvent.setAssignedUntil(assignedUntil);
        auditEvent.setPerformedByStaffUserId(staffUserId);
        auditEvent.setPerformedByLabel(staffLabel);
        auditEvent.setIdempotencyKey(cleanKey);
        auditEvent.setRequestFingerprint(requestFingerprint);
        roomAssignmentAuditEventRepository.saveAndFlush(auditEvent);

        if (claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), savedReplacement.getId(), 201);
        }

        return new IdempotentResult<>(roomAssignmentMapper.toResponse(savedReplacement), false, cleanKey);
    }

    private IdempotentResult<RoomAssignmentResponse> resolveAuditReplay(
            RoomAssignmentAuditEvent existing,
            String requestFingerprint,
            String cleanKey
    ) {
        if (!existing.getRequestFingerprint().equals(requestFingerprint)) {
            throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
        }
        RoomAssignment existingNew = roomAssignmentRepository.findById(existing.getNewAssignmentId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Room assignment not found with id: " + existing.getNewAssignmentId()
                ));
        return new IdempotentResult<>(roomAssignmentMapper.toResponse(existingNew), true, cleanKey);
    }

}
