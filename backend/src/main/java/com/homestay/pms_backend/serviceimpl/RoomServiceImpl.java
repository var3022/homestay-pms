package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.RoomCreateRequest;
import com.homestay.pms_backend.dto.request.RoomHousekeepingUpdateRequest;
import com.homestay.pms_backend.dto.request.RoomStatusUpdateRequest;
import com.homestay.pms_backend.dto.request.RoomUpdateRequest;
import com.homestay.pms_backend.dto.response.RoomResponse;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.HousekeepingStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.DuplicateResourceException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.RoomMapper;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.PublicBookingHoldRepository;
import com.homestay.pms_backend.repository.RoomAssignmentRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.service.RoomService;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;
import java.time.Instant;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional
public class RoomServiceImpl implements RoomService {

    private final RoomRepository roomRepository;
    private final PropertyRepository propertyRepository;
    private final RoomTypeRepository roomTypeRepository;
    private final RoomAssignmentRepository roomAssignmentRepository;
    private final ReservationRoomRepository reservationRoomRepository;
    private final EntityManager entityManager;
    private final RoomMapper roomMapper;
    private PublicBookingHoldRepository bookingHoldRepository;

    @Autowired(required = false)
    public void setBookingHoldRepository(PublicBookingHoldRepository repository) {
        this.bookingHoldRepository = repository;
    }


    @Override
    public RoomResponse createRoom(RoomCreateRequest request) {

        validatePropertyExists(request.getPropertyId());

        validateRoomTypeBelongsToProperty(
                request.getRoomTypeId(),
                request.getPropertyId()
        );

        validateOccupancy(
                request.getBaseOccupancy(),
                request.getMaxOccupancy()
        );

        validateRoomNumberDoesNotExist(
                request.getPropertyId(),
                request.getRoomNumber()
        );

        Room room = roomMapper.toEntity(request);

        Room savedRoom = roomRepository.saveAndFlush(room);

        return roomMapper.toResponse(savedRoom);
    }

    @Override
    @Transactional(readOnly = true)
    public RoomResponse getRoomById(UUID id) {

        Room room = roomRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room not found with id: " + id
                        )
                );

        return roomMapper.toResponse(room);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoomResponse> getRoomsByPropertyId(
            UUID propertyId) {

        validatePropertyExists(propertyId);

        return roomRepository.findByPropertyId(propertyId)
                .stream()
                .map(roomMapper::toResponse)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public List<RoomResponse> getRoomsByRoomTypeId(
            UUID roomTypeId) {

        validateRoomTypeExists(roomTypeId);

        return roomRepository.findByRoomTypeId(roomTypeId)
                .stream()
                .map(roomMapper::toResponse)
                .toList();
    }

    @Override
    public RoomResponse updateRoom(
            UUID id,
            RoomUpdateRequest request) {

        Room room = roomRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room not found with id: " + id
                        )
                );

        validateUpdatedOccupancy(room, request);

        if (request.getRoomNumber() != null
                && !request.getRoomNumber()
                .equals(room.getRoomNumber())) {

            validateRoomNumberDoesNotExist(
                    room.getPropertyId(),
                    request.getRoomNumber()
            );
        }

        roomMapper.updateEntity(room, request);

        Room updatedRoom = roomRepository.saveAndFlush(room);

        return roomMapper.toResponse(updatedRoom);
    }

    @Override
    public void activateRoom(UUID id) {

        Room room = roomRepository.findById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room not found with id: " + id
                        )
                );

        room.setActive(true);

        roomRepository.saveAndFlush(room);
    }

    @Override
    public void deactivateRoom(UUID id) {

        UUID roomTypeId = roomRepository.findRoomTypeIdById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room not found with id: " + id
                        )
                );

        // Lock Level 3 (RoomType) before Level 4 (Room) to match global lock order
        RoomType roomType = roomTypeRepository.findByIdForUpdate(roomTypeId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room type not found with id: " + roomTypeId
                        )
                );

        Room room = roomRepository.findByIdForUpdate(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room not found with id: " + id
                        )
                );
        entityManager.refresh(room);

        if (roomAssignmentRepository.hasActiveCheckedInReservation(id)) {
            throw new BusinessValidationException(
                    "Cannot deactivate room while it is occupied by an active checked-in reservation"
            );
        }

        if (room.isActive() && room.getStatus() != RoomStatus.OUT_OF_SERVICE) {
            validateCapacityReductionSafe(room.getPropertyId(), roomType);
        }

        room.setActive(false);

        roomRepository.saveAndFlush(room);
    }

    private void validatePropertyExists(UUID propertyId) {

        if (!propertyRepository.existsById(propertyId)) {
            throw new ResourceNotFoundException(
                    "Property not found with id: " + propertyId
            );
        }
    }

    private void validateRoomTypeExists(UUID roomTypeId) {

        if (!roomTypeRepository.existsById(roomTypeId)) {
            throw new ResourceNotFoundException(
                    "Room type not found with id: " + roomTypeId
            );
        }
    }

    private void validateRoomTypeBelongsToProperty(
            UUID roomTypeId,
            UUID propertyId) {

        RoomType roomType = roomTypeRepository.findById(roomTypeId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room type not found with id: " + roomTypeId
                        )
                );

        if (!roomType.getPropertyId().equals(propertyId)) {
            throw new BusinessValidationException(
                    "Room type does not belong to the specified property"
            );
        }

        if (!roomType.isActive()) {
        throw new BusinessValidationException(
                "Room type is inactive and cannot be used for new rooms"
        );
    }
    }

    private void validateRoomNumberDoesNotExist(
            UUID propertyId,
            String roomNumber) {

        if (roomRepository.existsByPropertyIdAndRoomNumber(
                propertyId,
                roomNumber)) {

            throw new DuplicateResourceException(
                    "Room with number '" + roomNumber
                            + "' already exists for this property"
            );
        }
    }

    private void validateOccupancy(
            Integer baseOccupancy,
            Integer maxOccupancy) {

        if (maxOccupancy < baseOccupancy) {
            throw new BusinessValidationException(
                    "Maximum occupancy cannot be less than base occupancy"
            );
        }
    }

    private void validateUpdatedOccupancy(
            Room room,
            RoomUpdateRequest request) {

        Integer baseOccupancy = request.getBaseOccupancy() != null
                ? request.getBaseOccupancy()
                : room.getBaseOccupancy();

        Integer maxOccupancy = request.getMaxOccupancy() != null
                ? request.getMaxOccupancy()
                : room.getMaxOccupancy();

        validateOccupancy(baseOccupancy, maxOccupancy);
    }

    @Override
    public RoomResponse updateRoomStatus(
            UUID id,
            RoomStatusUpdateRequest request) {

        UUID roomTypeId = roomRepository.findRoomTypeIdById(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room not found with id: " + id
                        ));

        // Lock Level 3 (RoomType) before Level 4 (Room) to match global lock order
        RoomType roomType = roomTypeRepository.findByIdForUpdate(roomTypeId)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room type not found with id: " + roomTypeId
                        ));

        Room room = roomRepository.findByIdForUpdate(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room not found with id: " + id
                        ));
        entityManager.refresh(room);

        RoomStatus newStatus = request.getStatus();

        if (room.getStatus() == newStatus) {
            throw new BusinessValidationException(
                    "Room is already in status: " + newStatus
            );
        }

        if (newStatus == RoomStatus.AVAILABLE && roomAssignmentRepository.hasActiveCheckedInReservation(id)) {
            throw new BusinessValidationException(
                    "Cannot mark room as AVAILABLE while it is occupied by an active checked-in reservation"
            );
        }

        if (newStatus == RoomStatus.OUT_OF_SERVICE
                && room.isActive()
                && room.getStatus() != RoomStatus.OUT_OF_SERVICE) {
            validateCapacityReductionSafe(room.getPropertyId(), roomType);
        }

        room.setStatus(newStatus);

        Room savedRoom = roomRepository.saveAndFlush(room);

        return roomMapper.toResponse(savedRoom);
    }

    private void validateCapacityReductionSafe(UUID propertyId, RoomType roomType) {
        long currentSellable = roomRepository.countByPropertyIdAndRoomTypeIdAndActiveTrueAndStatusNot(
                propertyId,
                roomType.getId(),
                RoomStatus.OUT_OF_SERVICE);
        long remainingSellable = Math.max(currentSellable - 1, 0L);

        List<Object[]> intervals = new ArrayList<>(
                reservationRoomRepository.findActiveDemandIntervals(
                        propertyId,
                        roomType.getId(),
                        List.of(
                                ReservationStatus.PENDING,
                                ReservationStatus.CONFIRMED,
                                ReservationStatus.CHECKED_IN
                        )));
        // Active temporary holds are inventory promises, just like pending
        // reservations, and must block staff capacity reductions.
        if (bookingHoldRepository != null) {
            intervals.addAll(bookingHoldRepository.findActiveDemandIntervals(
                    propertyId, roomType.getId(), Instant.now()));
        }

        if (intervals.isEmpty()) {
            return;
        }

        record DemandBoundary(LocalDate date, long delta) {}
        List<DemandBoundary> boundaries = new ArrayList<>(intervals.size() * 2);
        for (Object[] row : intervals) {
            LocalDate checkIn = (LocalDate) row[0];
            LocalDate checkOut = (LocalDate) row[1];
            long qty = ((Number) row[2]).longValue();
            if (qty > 0 && checkOut.isAfter(checkIn)) {
                boundaries.add(new DemandBoundary(checkIn, qty));
                boundaries.add(new DemandBoundary(checkOut, -qty));
            }
        }

        // Half-open [checkIn, checkOut): process departures (-qty) before arrivals (+qty) on the same date
        boundaries.sort(Comparator.comparing(DemandBoundary::date)
                .thenComparingLong(DemandBoundary::delta));

        long runningDemand = 0L;
        long peakDemand = 0L;
        LocalDate peakDate = null;

        for (DemandBoundary boundary : boundaries) {
            runningDemand += boundary.delta();
            if (runningDemand > peakDemand) {
                peakDemand = runningDemand;
                peakDate = boundary.date();
            }
        }

        if (remainingSellable < peakDemand) {
            throw new BusinessValidationException(
                    "Cannot reduce sellable capacity for room type '" + roomType.getName()
                            + "': active reservations require up to " + peakDemand
                            + " room(s) on overlapping dates (including " + peakDate
                            + "), leaving only " + remainingSellable + " sellable room(s).");
        }
    }

    @Override
    public RoomResponse updateHousekeepingStatus(
            UUID id,
            RoomHousekeepingUpdateRequest request) {

        if (request == null || request.getHousekeepingStatus() == null) {
            throw new BusinessValidationException("Housekeeping status must be provided");
        }

        Room room = roomRepository.findByIdForUpdate(id)
                .orElseThrow(() ->
                        new ResourceNotFoundException(
                                "Room not found with id: " + id
                        ));

        HousekeepingStatus currentStatus = room.getHousekeepingStatus();
        HousekeepingStatus newStatus = request.getHousekeepingStatus();

        if (currentStatus == newStatus) {
            throw new BusinessValidationException(
                    "Room is already in housekeeping status: " + newStatus
            );
        }

        if ((newStatus == HousekeepingStatus.DIRTY || newStatus == HousekeepingStatus.CLEANING_IN_PROGRESS)
                && roomAssignmentRepository.hasActiveCheckedInReservation(id)) {
            throw new BusinessValidationException(
                    "Cannot mark room as " + newStatus + " while it is occupied by an active checked-in reservation"
            );
        }

        boolean isValidTransition =
                (currentStatus == HousekeepingStatus.CLEAN && newStatus == HousekeepingStatus.DIRTY)
                || (currentStatus == HousekeepingStatus.DIRTY && (newStatus == HousekeepingStatus.CLEANING_IN_PROGRESS || newStatus == HousekeepingStatus.CLEAN))
                || (currentStatus == HousekeepingStatus.CLEANING_IN_PROGRESS && newStatus == HousekeepingStatus.CLEAN);

        if (!isValidTransition) {
            throw new BusinessValidationException(
                    "Invalid housekeeping status transition from " + currentStatus + " to " + newStatus
            );
        }

        room.setHousekeepingStatus(newStatus);

        Room savedRoom = roomRepository.saveAndFlush(room);

        return roomMapper.toResponse(savedRoom);
    }
}