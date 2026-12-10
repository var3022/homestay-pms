package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.request.ReservationRoomAddRequest;
import com.homestay.pms_backend.dto.response.ReservationRoomResponse;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.RoomType;
import com.homestay.pms_backend.enums.ReservationRoomStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.ReservationRoomMapper;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.repository.RoomTypeRepository;
import com.homestay.pms_backend.service.ReservationPricingService;
import com.homestay.pms_backend.service.ReservationRoomService;
import com.homestay.pms_backend.service.RoomInventoryCalculator;
import com.homestay.pms_backend.repository.PublicBookingHoldRepository;
import java.time.Instant;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class ReservationRoomServiceImpl implements ReservationRoomService {

    private final ReservationRoomRepository reservationRoomRepository;
    private PublicBookingHoldRepository bookingHoldRepository;

    @Autowired(required = false)
    public void setBookingHoldRepository(PublicBookingHoldRepository repository) {
        this.bookingHoldRepository = repository;
    }

    private final ReservationRoomMapper reservationRoomMapper;
    private final ReservationRepository reservationRepository;
    private final RoomTypeRepository roomTypeRepository;
    private final RoomRepository roomRepository;
    private final ReservationPricingService reservationPricingService;

    public ReservationRoomServiceImpl(
            ReservationRoomRepository reservationRoomRepository,
            ReservationRoomMapper reservationRoomMapper,
            ReservationRepository reservationRepository,
            RoomTypeRepository roomTypeRepository,
            RoomRepository roomRepository) {
        this(reservationRoomRepository, reservationRoomMapper, reservationRepository, roomTypeRepository, roomRepository, null);
    }

    @Autowired
    public ReservationRoomServiceImpl(
            ReservationRoomRepository reservationRoomRepository,
            ReservationRoomMapper reservationRoomMapper,
            ReservationRepository reservationRepository,
            RoomTypeRepository roomTypeRepository,
            RoomRepository roomRepository,
            @Autowired(required = false) ReservationPricingService reservationPricingService) {
        this.reservationRoomRepository = reservationRoomRepository;
        this.reservationRoomMapper = reservationRoomMapper;
        this.reservationRepository = reservationRepository;
        this.roomTypeRepository = roomTypeRepository;
        this.roomRepository = roomRepository;
        this.reservationPricingService = reservationPricingService != null ? reservationPricingService : new ReservationPricingService();
    }

    @Override
    public ReservationRoomResponse addReservationRoom(ReservationRoomAddRequest request) {

        if (request.getUnitPrice() == null) {
            throw new BusinessValidationException("Unit price must not be null");
        }
        if (request.getUnitPrice().compareTo(BigDecimal.ZERO) < 0) {
            throw new BusinessValidationException("Unit price cannot be negative");
        }

        Reservation reservation = reservationRepository.findByIdForUpdate(request.getReservationId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Reservation not found with id: " + request.getReservationId()
                ));

        if (reservation.getStatus() == ReservationStatus.CANCELLED) {
            throw new BusinessValidationException("Cannot add rooms to a cancelled reservation");
        }
        if (reservation.getStatus() == ReservationStatus.CHECKED_IN) {
            throw new BusinessValidationException("Cannot add rooms to a checked-in reservation");
        }
        if (reservation.getStatus() == ReservationStatus.CHECKED_OUT) {
            throw new BusinessValidationException("Cannot add rooms to a checked-out reservation");
        }
        if (reservation.getStatus() == ReservationStatus.NO_SHOW) {
            throw new BusinessValidationException("Cannot add rooms to a no-show reservation");
        }

        RoomType roomType = roomTypeRepository.findByIdForUpdate(request.getRoomTypeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Room type not found with id: " + request.getRoomTypeId()
                ));

        if (!roomType.getPropertyId().equals(reservation.getPropertyId())) {
            throw new BusinessValidationException(
                    "The selected room type does not belong to the reservation property");
        }

        if (!roomType.isActive()) {
            throw new BusinessValidationException(
                    "The selected room type is inactive: " + roomType.getName());
        }

        List<ReservationRoom> existingRooms =
                reservationRoomRepository.findByReservationId(reservation.getId());

        int existingActiveQuantity = existingRooms.stream()
                .filter(r -> r.getStatus() != ReservationRoomStatus.CANCELLED)
                .filter(r -> r.getRoomTypeId().equals(request.getRoomTypeId()))
                .mapToInt(r -> r.getQuantity() - r.getCancelledQuantity())
                .sum();

        long totalRooms = roomRepository.countByPropertyIdAndRoomTypeIdAndActiveTrueAndStatusNot(
                reservation.getPropertyId(),
                request.getRoomTypeId(),
                RoomStatus.OUT_OF_SERVICE);

        List<Object[]> demandIntervals = new java.util.ArrayList<>(
                reservationRoomRepository.findActiveDemandIntervalsExcludingReservation(
                        reservation.getPropertyId(),
                        request.getRoomTypeId(),
                        List.of(ReservationStatus.PENDING, ReservationStatus.CONFIRMED,
                                ReservationStatus.CHECKED_IN),
                        reservation.getId()));
        if (bookingHoldRepository != null) {
            demandIntervals.addAll(bookingHoldRepository.findActiveDemandIntervals(
                    reservation.getPropertyId(), request.getRoomTypeId(), Instant.now()));
        }
        long alreadyReservedByOthers = RoomInventoryCalculator.maxOverlappingUnits(
                demandIntervals, reservation.getCheckInDate(), reservation.getCheckOutDate());
        long availableExcludingThis = totalRooms - alreadyReservedByOthers;
        int totalRequiredQuantity = existingActiveQuantity + request.getQuantity();

        if (totalRequiredQuantity > availableExcludingThis) {
            long remainingAvailable = Math.max(availableExcludingThis - existingActiveQuantity, 0L);
            throw new BusinessValidationException(
                    "Insufficient availability for room type '"
                            + roomType.getName()
                            + "'. Total required: "
                            + totalRequiredQuantity
                            + " (existing: " + existingActiveQuantity + ", requested addition: " + request.getQuantity() + ")"
                            + ", available capacity: "
                            + Math.max(availableExcludingThis, 0L)
                            + " (can add at most: " + remainingAvailable + ")");
        }

        ReservationRoom reservationRoom =
                reservationRoomMapper.toEntity(request);

        BigDecimal subtotal = reservationPricingService.calculateAccommodationSubtotal(
                request.getQuantity(),
                0,
                request.getUnitPrice(),
                reservation.getCheckInDate(),
                reservation.getCheckOutDate()
        );
        reservationRoom.setSubtotal(subtotal);

        ReservationRoom savedReservationRoom =
                reservationRoomRepository.saveAndFlush(reservationRoom);

        return reservationRoomMapper.toResponse(savedReservationRoom);
    }

    @Override
    @Transactional(readOnly = true)
    public ReservationRoomResponse getReservationRoomById(UUID id) {

        ReservationRoom reservationRoom =
                reservationRoomRepository.findById(id)
                        .orElseThrow(() ->
                                new ResourceNotFoundException(
                                        "Reservation room not found with id: "
                                                + id
                                ));

        return reservationRoomMapper.toResponse(reservationRoom);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ReservationRoomResponse> getReservationRoomsByReservationId(
            UUID reservationId) {

        if (!reservationRepository.existsById(reservationId)) {
            throw new ResourceNotFoundException(
                    "Reservation not found with id: " + reservationId
            );
        }

        return reservationRoomRepository
                .findByReservationId(reservationId)
                .stream()
                .map(reservationRoomMapper::toResponse)
                .toList();
    }
}