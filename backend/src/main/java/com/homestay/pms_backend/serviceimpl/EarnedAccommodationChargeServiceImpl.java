package com.homestay.pms_backend.serviceimpl;

import com.homestay.pms_backend.dto.IdempotentResult;
import com.homestay.pms_backend.dto.request.EarnedChargePostRequest;
import com.homestay.pms_backend.dto.response.EarnedAccommodationChargeResponse;
import com.homestay.pms_backend.dto.response.FolioFinancialSummaryResponse;
import com.homestay.pms_backend.entity.GuestEarnedAccommodationCharge;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.GuestFolioAuditEvent;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.entity.ReservationRoom;
import com.homestay.pms_backend.entity.Room;
import com.homestay.pms_backend.entity.RoomAssignment;
import com.homestay.pms_backend.enums.EarnedChargeStatus;
import com.homestay.pms_backend.enums.FolioAuditAction;
import com.homestay.pms_backend.enums.FolioStatus;
import com.homestay.pms_backend.enums.IdempotencyOperation;
import com.homestay.pms_backend.enums.ReservationRoomStatus;
import com.homestay.pms_backend.enums.ReservationStatus;
import com.homestay.pms_backend.enums.RoomAssignmentStatus;
import com.homestay.pms_backend.exception.BusinessValidationException;
import com.homestay.pms_backend.exception.IdempotencyConflictException;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.mapper.EarnedAccommodationChargeMapper;
import com.homestay.pms_backend.repository.GuestEarnedAccommodationChargeRepository;
import com.homestay.pms_backend.repository.GuestFolioAuditEventRepository;
import com.homestay.pms_backend.repository.GuestFolioRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import com.homestay.pms_backend.repository.ReservationRoomRepository;
import com.homestay.pms_backend.repository.RoomAssignmentRepository;
import com.homestay.pms_backend.repository.RoomRepository;
import com.homestay.pms_backend.security.authorization.StaffAuthorizationService;
import com.homestay.pms_backend.service.ClaimOutcome;
import com.homestay.pms_backend.service.EarnedAccommodationChargeService;
import com.homestay.pms_backend.service.IdempotencyFingerprintService;
import com.homestay.pms_backend.service.IdempotencyService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Date;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
public class EarnedAccommodationChargeServiceImpl implements EarnedAccommodationChargeService {

    private static final Logger log = LoggerFactory.getLogger(EarnedAccommodationChargeServiceImpl.class);

    public static final String DEBIT_ACCOUNT_CODE = "1100";  // Guest Ledger / Accounts Receivable
    public static final String CREDIT_ACCOUNT_CODE = "4000"; // Homestay Room Revenue

    private final GuestEarnedAccommodationChargeRepository chargeRepository;
    private final GuestFolioRepository guestFolioRepository;
    private final GuestFolioAuditEventRepository folioAuditEventRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationRoomRepository reservationRoomRepository;
    private final RoomAssignmentRepository roomAssignmentRepository;
    private final RoomRepository roomRepository;
    private final PropertyRepository propertyRepository;
    private final JdbcTemplate jdbcTemplate;
    private final StaffAuthorizationService staffAuthorizationService;
    private final IdempotencyFingerprintService fingerprintService;
    private final EarnedAccommodationChargeMapper chargeMapper;
    private final IdempotencyService idempotencyService;

    @Autowired
    public EarnedAccommodationChargeServiceImpl(
            GuestEarnedAccommodationChargeRepository chargeRepository,
            GuestFolioRepository guestFolioRepository,
            GuestFolioAuditEventRepository folioAuditEventRepository,
            ReservationRepository reservationRepository,
            ReservationRoomRepository reservationRoomRepository,
            RoomAssignmentRepository roomAssignmentRepository,
            RoomRepository roomRepository,
            PropertyRepository propertyRepository,
            JdbcTemplate jdbcTemplate,
            StaffAuthorizationService staffAuthorizationService,
            IdempotencyFingerprintService fingerprintService,
            EarnedAccommodationChargeMapper chargeMapper,
            @Autowired(required = false) IdempotencyService idempotencyService
    ) {
        this.chargeRepository = chargeRepository;
        this.guestFolioRepository = guestFolioRepository;
        this.folioAuditEventRepository = folioAuditEventRepository;
        this.reservationRepository = reservationRepository;
        this.reservationRoomRepository = reservationRoomRepository;
        this.roomAssignmentRepository = roomAssignmentRepository;
        this.roomRepository = roomRepository;
        this.propertyRepository = propertyRepository;
        this.jdbcTemplate = jdbcTemplate;
        this.staffAuthorizationService = staffAuthorizationService;
        this.fingerprintService = fingerprintService;
        this.chargeMapper = chargeMapper;
        this.idempotencyService = idempotencyService;
    }

    @Override
    @Transactional
    public List<EarnedAccommodationChargeResponse> postEarnedAccommodationCharges(
            UUID folioId, String idempotencyKey, EarnedChargePostRequest request
    ) {
        return postEarnedAccommodationChargesIdempotent(folioId, idempotencyKey, request).data();
    }

    @Override
    @Transactional
    public IdempotentResult<List<EarnedAccommodationChargeResponse>> postEarnedAccommodationChargesIdempotent(
            UUID folioId, String idempotencyKey, EarnedChargePostRequest request
    ) {
        if (idempotencyKey == null || idempotencyKey.trim().isEmpty()) {
            throw new BusinessValidationException("Idempotency-Key header is required for posting earned accommodation charges");
        }
        String cleanIdempotencyKey = idempotencyKey.trim();
        if (cleanIdempotencyKey.length() > 128) {
            throw new BusinessValidationException("Idempotency-Key must not exceed 128 characters");
        }

        if (request == null) {
            request = new EarnedChargePostRequest();
        }

        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (folio.getStatus() != FolioStatus.OPEN) {
            throw new BusinessValidationException("Cannot post earned charges for folio with status: " + folio.getStatus());
        }

        Property property = propertyRepository.findById(folio.getPropertyId())
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + folio.getPropertyId()));

        // TAX SAFETY FAIL-CLOSED CHECK:
        record PropertyTaxSettings(Boolean isTaxEnabled, String taxIdNumber, String roomRevenueTaxPolicy) {}
        PropertyTaxSettings taxSettings = jdbcTemplate.query(
                "SELECT is_tax_enabled, tax_id_number, room_revenue_tax_policy FROM property_financial_settings WHERE property_id = ?",
                rs -> rs.next()
                        ? new PropertyTaxSettings(rs.getBoolean("is_tax_enabled"), rs.getString("tax_id_number"), rs.getString("room_revenue_tax_policy"))
                        : new PropertyTaxSettings(false, null, "UNVERIFIED"),
                property.getId()
        );
        if (!"TAX_EXCLUDED_PURE_REVENUE".equals(taxSettings.roomRevenueTaxPolicy())) {
            throw new BusinessValidationException("Earned accommodation charges cannot be posted: property tax policy is '"
                    + taxSettings.roomRevenueTaxPolicy() + "', which requires explicit verification or automated GST tax splitting (V17 requires verified 'TAX_EXCLUDED_PURE_REVENUE')");
        }
        if (Boolean.TRUE.equals(taxSettings.isTaxEnabled()) || (taxSettings.taxIdNumber() != null && !taxSettings.taxIdNumber().isBlank())) {
            throw new BusinessValidationException("Tax calculation is enabled or property has registered tax ID, but no automated GST/tax engine is configured in V17");
        }

        // Timezone and property date resolution
        String tz = property.getTimezone() != null && !property.getTimezone().isBlank() ? property.getTimezone() : "Asia/Kolkata";
        LocalDate propertyToday = LocalDate.now(ZoneId.of(tz));

        // Check property locked accounting date
        LocalDate lockedUntil = jdbcTemplate.query(
                "SELECT books_locked_until_date FROM property_financial_settings WHERE property_id = ?",
                rs -> rs.next() ? rs.getObject("books_locked_until_date", LocalDate.class) : null,
                property.getId()
        );

        // Generate canonical fingerprint
        String requestFingerprint = fingerprintService.generateEarnedChargePostFingerprint(folioId, request);

        // STEP 1: Durable Financial Idempotency Check (survives api_idempotency_keys expiry/purging)
        List<GuestEarnedAccommodationCharge> existingCharges =
                chargeRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanIdempotencyKey);

        if (!existingCharges.isEmpty()) {
            GuestEarnedAccommodationCharge first = existingCharges.get(0);
            if (!first.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for earned charge idempotency key [{}]: expected [{}], got [{}]",
                        cleanIdempotencyKey, first.getRequestFingerprint(), requestFingerprint);
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            log.info("Replaying {} existing earned accommodation charge(s) for idempotency key [{}]",
                    existingCharges.size(), cleanIdempotencyKey);
            return new IdempotentResult<>(mapChargeResponses(existingCharges), true, cleanIdempotencyKey);
        }

        // STEP 2: HTTP Idempotency Claim (for concurrent IN_PROGRESS detection)
        UUID principalId = idempotencyService != null ? idempotencyService.resolvePrincipalId() : IdempotencyServiceImpl.ANONYMOUS_PRINCIPAL_ID;
        ClaimOutcome claimOutcome = null;
        if (idempotencyService != null) {
            claimOutcome = idempotencyService.claimKey(
                    property.getId(),
                    IdempotencyOperation.POST_EARNED_ROOM_CHARGE,
                    principalId,
                    cleanIdempotencyKey,
                    requestFingerprint
            );
            if (claimOutcome instanceof ClaimOutcome.Replay replay) {
                List<GuestEarnedAccommodationCharge> replayed =
                        chargeRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanIdempotencyKey);
                if (replayed.isEmpty()) {
                    replayed = chargeRepository.findById(replay.resourceId()).map(List::of).orElse(List.of());
                }
                return new IdempotentResult<>(mapChargeResponses(replayed), true, cleanIdempotencyKey);
            }
        }

        // Acquire lock on parent reservation
        Reservation reservation = reservationRepository.findByIdForUpdate(folio.getReservationId())
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + folio.getReservationId()));

        // Double-check idempotency after acquiring the lock in case a concurrent thread committed under this same key
        List<GuestEarnedAccommodationCharge> postLockExisting =
                chargeRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanIdempotencyKey);
        if (!postLockExisting.isEmpty()) {
            GuestEarnedAccommodationCharge first = postLockExisting.get(0);
            if (!first.getRequestFingerprint().equals(requestFingerprint)) {
                log.warn("Payload mismatch for earned charge idempotency key [{}] after lock: expected [{}], got [{}]",
                        cleanIdempotencyKey, first.getRequestFingerprint(), requestFingerprint);
                throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
            }
            log.info("Replaying {} existing earned accommodation charge(s) after lock acquisition for idempotency key [{}]",
                    postLockExisting.size(), cleanIdempotencyKey);
            return new IdempotentResult<>(mapChargeResponses(postLockExisting), true, cleanIdempotencyKey);
        }

        // PHYSICAL OCCUPANCY VERIFICATION
        if (reservation.getStatus() != ReservationStatus.CHECKED_IN && reservation.getStatus() != ReservationStatus.CHECKED_OUT) {
            throw new BusinessValidationException("Cannot post earned accommodation charges for reservation with status "
                    + reservation.getStatus() + ". Reservation must be CHECKED_IN or CHECKED_OUT to verify physical occupancy.");
        }

        // DETERMINE EFFECTIVE CHECKOUT OCCUPANCY BOUND
        LocalDate effectiveEndDate = reservation.getCheckOutDate();
        if (reservation.getStatus() == ReservationStatus.CHECKED_OUT && reservation.getActualCheckedOutAt() != null) {
            LocalDate actualCheckoutDay = reservation.getActualCheckedOutAt().atZone(ZoneId.of(tz)).toLocalDate();
            if (actualCheckoutDay.isBefore(effectiveEndDate)) {
                effectiveEndDate = actualCheckoutDay;
            }
        }

        // DETERMINE CANDIDATE SERVICE DATES
        List<LocalDate> targetDates = new ArrayList<>();
        if (request.getServiceDate() != null) {
            LocalDate targetDate = request.getServiceDate();
            if (!targetDate.isBefore(propertyToday)) {
                throw new BusinessValidationException("Future or same-day room-nights cannot be posted as earned accommodation. Service date "
                        + targetDate + " must be strictly before current property date " + propertyToday);
            }
            if (targetDate.isBefore(reservation.getCheckInDate()) || !targetDate.isBefore(effectiveEndDate)) {
                throw new BusinessValidationException("Service date " + targetDate
                        + " is outside reservation stay range [" + reservation.getCheckInDate() + " to " + effectiveEndDate + ")");
            }
            if (lockedUntil != null && !targetDate.isAfter(lockedUntil)) {
                throw new BusinessValidationException("Accounting date " + targetDate
                        + " is in a locked accounting period (books locked until " + lockedUntil + ")");
            }
            targetDates.add(targetDate);
        } else {
            LocalDate d = reservation.getCheckInDate();
            while (d.isBefore(effectiveEndDate) && d.isBefore(propertyToday)) {
                if (lockedUntil == null || d.isAfter(lockedUntil)) {
                    targetDates.add(d);
                }
                d = d.plusDays(1);
            }
        }

        if (targetDates.isEmpty()) {
            if (request.getServiceDate() == null) {
                if (lockedUntil != null && reservation.getCheckInDate().compareTo(lockedUntil) <= 0) {
                    throw new BusinessValidationException("All eligible room-nights are in locked accounting periods (books locked until " + lockedUntil + ")");
                }
                throw new BusinessValidationException("No completed room-nights are eligible for earned charge posting for reservation "
                        + reservation.getId() + " as of " + propertyToday);
            }
        }

        // RETRIEVE ACTIVE RESERVATION ROOMS
        List<ReservationRoom> reservationRooms = reservationRoomRepository.findByReservationId(reservation.getId());
        List<ReservationRoom> activeRooms = reservationRooms.stream()
                .filter(rr -> rr.getStatus() != ReservationRoomStatus.CANCELLED)
                .toList();

        if (activeRooms.isEmpty()) {
            throw new BusinessValidationException("No active rooms found for reservation " + reservation.getId());
        }

        // ASSEMBLE CANDIDATE ROOM-NIGHT POSTINGS
        record CandidateRoomNight(LocalDate serviceDate, ReservationRoom reservationRoom, RoomAssignment assignment, Room room, BigDecimal amount) {}
        List<CandidateRoomNight> candidates = new ArrayList<>();

        for (LocalDate date : targetDates) {
            for (ReservationRoom rr : activeRooms) {
                int activeQuantity = Math.max(0, rr.getQuantity() - rr.getCancelledQuantity());
                if (activeQuantity == 0) {
                    continue;
                }

                long postedForResRoom = chargeRepository.countByReservationRoomIdAndServiceDate(rr.getId(), date);
                if (postedForResRoom >= activeQuantity) {
                    if (request.getServiceDate() != null) {
                        throw new BusinessValidationException("Earned accommodation charge for reservation room "
                                + rr.getId() + " on " + date + " has already been posted up to active capacity (" + activeQuantity + ")");
                    }
                    continue;
                }

                if (rr.getUnitPrice() == null || rr.getUnitPrice().compareTo(BigDecimal.ZERO) <= 0) {
                    throw new BusinessValidationException("Cannot post earned accommodation charge for room with zero or null nightly rate");
                }
                BigDecimal nightlyAmount = rr.getUnitPrice().setScale(2, RoundingMode.HALF_UP);

                List<RoomAssignment> assignments = roomAssignmentRepository.findByReservationRoomId(rr.getId());
                Optional<RoomAssignment> matchingAssignment = assignments.stream()
                        .filter(ra -> ra.getStatus() == RoomAssignmentStatus.ASSIGNED || ra.getStatus() == RoomAssignmentStatus.RELEASED)
                        .filter(ra -> !date.isBefore(ra.getAssignedFrom()) && date.isBefore(ra.getAssignedUntil()))
                        .findFirst();

                if (matchingAssignment.isEmpty()) {
                    if (request.getServiceDate() != null) {
                        throw new BusinessValidationException("No valid room assignment found for reservation on " + date);
                    }
                    continue; // In batch mode, skip unassigned room units
                }

                RoomAssignment ra = matchingAssignment.get();
                boolean alreadyPosted = chargeRepository.existsByPropertyIdAndRoomAssignmentIdAndServiceDate(
                        property.getId(), ra.getId(), date
                );

                if (alreadyPosted) {
                    if (request.getServiceDate() != null) {
                        throw new BusinessValidationException("Earned accommodation charge for room assignment "
                                + ra.getId() + " on " + date + " has already been posted.");
                    }
                    continue; // In batch mode, skip already posted nights
                }

                Room room = roomRepository.findById(ra.getRoomId())
                        .orElseThrow(() -> new ResourceNotFoundException("Room not found with id: " + ra.getRoomId()));

                boolean physicalRoomPosted = chargeRepository.existsByPropertyIdAndRoomIdAndServiceDate(
                        property.getId(), room.getId(), date
                );
                if (physicalRoomPosted) {
                    if (request.getServiceDate() != null) {
                        throw new BusinessValidationException("Earned accommodation charge for physical room "
                                + room.getRoomNumber() + " on " + date + " has already been posted.");
                    }
                    continue;
                }

                boolean candidateDuplicate = candidates.stream().anyMatch(c ->
                        c.room().getId().equals(room.getId()) && c.serviceDate().equals(date)
                );
                if (candidateDuplicate) {
                    continue;
                }

                candidates.add(new CandidateRoomNight(date, rr, ra, room, nightlyAmount));
            }
        }

        if (candidates.isEmpty()) {
            throw new BusinessValidationException("All eligible completed room-nights for folio "
                    + folio.getFolioNumber() + " have already been posted.");
        }

        // Sort candidates deterministically by serviceDate, then room assignment
        candidates.sort(Comparator.comparing(CandidateRoomNight::serviceDate)
                .thenComparing(c -> c.assignment().getId()));

        // RESOLVE POSTING ACCOUNTS
        UUID debitAccountId = findPostingAccount(property.getId(), DEBIT_ACCOUNT_CODE);
        UUID creditAccountId = findPostingAccount(property.getId(), CREDIT_ACCOUNT_CODE);
        String actor = resolveCurrentActor();

        List<GuestEarnedAccommodationCharge> savedCharges = new ArrayList<>();

        for (CandidateRoomNight candidate : candidates) {
            UUID periodId = findOpenAccountingPeriod(property.getId(), candidate.serviceDate());
            UUID chargeId = UUID.randomUUID();
            UUID journalEntryId = UUID.randomUUID();
            String chargeNumber = "CHG-" + property.getCode() + "-" + chargeRepository.getNextChargeSequenceValue();
            String journalEntryNumber = "JE-" + property.getCode() + "-" + chargeRepository.getNextJournalSequenceValue();
            String jeIdempotencyKey = cleanIdempotencyKey + ":" + candidate.assignment().getId() + ":" + candidate.serviceDate();

            // 1. Insert balanced draft journal entry
            insertJournalEntryDraft(
                    journalEntryId, property.getId(), periodId, journalEntryNumber,
                    candidate.serviceDate(), jeIdempotencyKey, chargeId, actor,
                    folio.getFolioNumber(), candidate.room().getRoomNumber()
            );

            // 2. Insert journal lines (Debit 1100 Guest AR, Credit 4000 Room Revenue)
            insertJournalLines(
                    property.getId(), journalEntryId, debitAccountId, creditAccountId,
                    candidate.amount(), folio, reservation.getId(), candidate.room(), candidate.serviceDate()
            );

            // 3. Post journal entry via V7 stored procedure
            executePostJournalEntry(journalEntryId, actor);

            // 4. Insert earned accommodation charge (immutable trigger verifies posted JE)
            GuestEarnedAccommodationCharge charge = new GuestEarnedAccommodationCharge();
            charge.setId(chargeId);
            charge.setPropertyId(property.getId());
            charge.setFolioId(folio.getId());
            charge.setReservationId(reservation.getId());
            charge.setGuestId(folio.getGuestId());
            charge.setReservationRoomId(candidate.reservationRoom().getId());
            charge.setRoomAssignmentId(candidate.assignment().getId());
            charge.setRoomId(candidate.room().getId());
            charge.setServiceDate(candidate.serviceDate());
            charge.setChargeNumber(chargeNumber);
            charge.setAmount(candidate.amount());
            charge.setCurrency("INR");
            charge.setStatus(EarnedChargeStatus.POSTED);
            charge.setDebitAccountId(debitAccountId);
            charge.setCreditAccountId(creditAccountId);
            charge.setJournalEntryId(journalEntryId);
            charge.setIdempotencyKey(cleanIdempotencyKey);
            charge.setRequestFingerprint(requestFingerprint);
            charge.setPostedAt(Instant.now());
            charge.setCreatedAt(Instant.now());
            charge.setCreatedBy(actor);

            GuestEarnedAccommodationCharge savedCharge;
            try {
                savedCharge = chargeRepository.saveAndFlush(charge);
            } catch (DataIntegrityViolationException dive) {
                List<GuestEarnedAccommodationCharge> concurrent =
                        chargeRepository.findByPropertyIdAndIdempotencyKey(property.getId(), cleanIdempotencyKey);
                if (!concurrent.isEmpty()) {
                    GuestEarnedAccommodationCharge winner = concurrent.get(0);
                    if (!winner.getRequestFingerprint().equals(requestFingerprint)) {
                        throw new IdempotencyConflictException("The idempotency key is already used with a different request payload.");
                    }
                    return new IdempotentResult<>(mapChargeResponses(concurrent), true, cleanIdempotencyKey);
                }
                throw dive;
            }

            // 5. Emit GuestFolioAuditEvent
            String auditPayload = String.format(
                    "{\"chargeNumber\":\"%s\",\"roomNumber\":\"%s\",\"serviceDate\":\"%s\",\"amount\":%s,\"journalEntryNumber\":\"%s\",\"idempotencyKey\":\"%s\"}",
                    chargeNumber, candidate.room().getRoomNumber(), candidate.serviceDate(), candidate.amount(), journalEntryNumber, cleanIdempotencyKey
            );
            folioAuditEventRepository.save(new GuestFolioAuditEvent(
                    property.getId(), folio.getId(), actor, FolioAuditAction.ROOM_CHARGE_POSTED, auditPayload
            ));

            savedCharges.add(savedCharge);
        }

        // Complete HTTP idempotency claim
        if (idempotencyService != null && claimOutcome instanceof ClaimOutcome.Claimed claimed) {
            idempotencyService.completeClaim(claimed.claimId(), savedCharges.get(0).getId(), 201);
        }

        return new IdempotentResult<>(mapChargeResponses(savedCharges), false, cleanIdempotencyKey);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EarnedAccommodationChargeResponse> getEarnedChargesForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        List<GuestEarnedAccommodationCharge> charges = chargeRepository
                .findByPropertyIdAndFolioIdOrderByServiceDateAsc(folio.getPropertyId(), folio.getId());

        return mapChargeResponses(charges);
    }

    @Override
    @Transactional(readOnly = true)
    public FolioFinancialSummaryResponse getFolioFinancialSummary(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        FolioFinancialSummaryResponse summary = new FolioFinancialSummaryResponse();
        summary.setFolioId(folio.getId());
        summary.setFolioNumber(folio.getFolioNumber());
        summary.setPropertyId(folio.getPropertyId());
        summary.setReservationId(folio.getReservationId());
        summary.setGuestId(folio.getGuestId());
        summary.setCurrency(folio.getCurrency() != null ? folio.getCurrency() : "INR");

        // 1. Estimated accommodation charges from reservation_rooms
        BigDecimal estimatedAcc = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(subtotal), 0.00) FROM reservation_rooms WHERE reservation_id = ? AND status != 'CANCELLED'",
                BigDecimal.class,
                folio.getReservationId()
        );
        summary.setEstimatedAccommodationCharges(estimatedAcc != null ? estimatedAcc.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));

        // 2. Draft incidentals from guest_folio_lines
        BigDecimal draftInc = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_folio_lines WHERE folio_id = ? AND status != 'CANCELLED'",
                BigDecimal.class,
                folio.getId()
        );
        summary.setDraftIncidentals(draftInc != null ? draftInc.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));

        // 3. Posted earned charges from guest_earned_accommodation_charges
        BigDecimal postedCharges = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_earned_accommodation_charges WHERE folio_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                folio.getId()
        );
        summary.setPostedEarnedCharges(postedCharges != null ? postedCharges.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));

        // 4. Advance receipts held from guest_advance_receipts
        BigDecimal advanceReceipts = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_advance_receipts WHERE folio_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                folio.getId()
        );
        summary.setAdvanceReceiptsTotal(advanceReceipts != null ? advanceReceipts.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));

        // 5. Deposit applications total from guest_deposit_applications
        BigDecimal depositApplications = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_deposit_applications WHERE folio_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                folio.getId()
        );
        summary.setDepositApplicationsTotal(depositApplications != null ? depositApplications.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));

        // 5b. Direct Guest AR collections total from guest_ar_collections
        BigDecimal directArCollections = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(amount), 0.00) FROM guest_ar_collections WHERE folio_id = ? AND status = 'POSTED'",
                BigDecimal.class,
                folio.getId()
        );
        summary.setDirectArCollectionsTotal(directArCollections != null ? directArCollections.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));

        // 6. Authoritative Guest Accounts Receivable = postedEarnedCharges - depositApplications - directArCollections
        // Unapplied advance deposits are NEVER subtracted from actual outstanding receivable.
        BigDecimal guestAr = summary.getPostedEarnedCharges()
                .subtract(summary.getDepositApplicationsTotal())
                .subtract(summary.getDirectArCollectionsTotal())
                .setScale(2, RoundingMode.HALF_UP);
        summary.setActualOutstandingReceivable(guestAr);
        summary.setGuestAccountsReceivable(guestAr);

        // 7. Unapplied advance deposits held as liability in Account 2100 = advanceReceiptsTotal - depositApplications
        BigDecimal netUnapplied = summary.getAdvanceReceiptsTotal().subtract(summary.getDepositApplicationsTotal()).setScale(2, RoundingMode.HALF_UP);
        summary.setUnappliedDepositLiability(netUnapplied);
        summary.setNetUnappliedDeposits(netUnapplied);

        // 8. Planning estimate only: projected net balance due at settlement = actualOutstandingReceivable - unappliedDepositLiability
        // This is strictly a planning estimate for checkout settlement, not an authoritative GL balance or ledger offset.
        BigDecimal settlementBalance = guestAr.subtract(netUnapplied).setScale(2, RoundingMode.HALF_UP);
        summary.setHypotheticalSettlementRemaining(settlementBalance);
        summary.setProjectedSettlementBalance(settlementBalance);

        // 9. Folio-attributed general ledger balance for Account 1100 (Guest AR)
        // Strictly filters to journal entries originated by this folio's earned accommodation charges, deposit applications, and AR collections
        BigDecimal folioGlAr = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.debit_amount - jl.credit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON jl.journal_entry_id = je.id
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE a.account_code = '1100'
                  AND je.status = 'POSTED'
                  AND je.source_type IN ('ROOM_CHARGE', 'DEPOSIT_APPLICATION', 'GUEST_AR_COLLECTION')
                  AND jl.property_id = ?
                  AND jl.journal_entry_id IN (
                      SELECT journal_entry_id FROM guest_earned_accommodation_charges
                      WHERE folio_id = ? AND status = 'POSTED'
                      UNION
                      SELECT journal_entry_id FROM guest_deposit_applications
                      WHERE folio_id = ? AND status = 'POSTED'
                      UNION
                      SELECT journal_entry_id FROM guest_ar_collections
                      WHERE folio_id = ? AND status = 'POSTED'
                  )
                """,
                BigDecimal.class,
                folio.getPropertyId(), folio.getId(), folio.getId(), folio.getId()
        );
        BigDecimal folioGlArVal = folioGlAr != null ? folioGlAr.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        summary.setFolioLedgerGuestArBalance(folioGlArVal);
        summary.setLedgerGuestArBalance(folioGlArVal);

        // 10. Folio-attributed general ledger balance for Account 2100 (Advance Deposits Liability)
        // Strictly filters to journal entries originated by this folio's advance receipts and deposit applications
        BigDecimal folioGlAdvance = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.credit_amount - jl.debit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON jl.journal_entry_id = je.id
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE a.account_code = '2100'
                  AND je.status = 'POSTED'
                  AND je.source_type IN ('ADVANCE_RECEIPT', 'DEPOSIT_APPLICATION')
                  AND jl.property_id = ?
                  AND jl.journal_entry_id IN (
                      SELECT journal_entry_id FROM guest_advance_receipts
                      WHERE folio_id = ? AND status = 'POSTED'
                      UNION
                      SELECT journal_entry_id FROM guest_deposit_applications
                      WHERE folio_id = ? AND status = 'POSTED'
                  )
                """,
                BigDecimal.class,
                folio.getPropertyId(), folio.getId(), folio.getId()
        );
        BigDecimal folioGlAdvanceVal = folioGlAdvance != null ? folioGlAdvance.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
        summary.setFolioLedgerAdvanceDepositsBalance(folioGlAdvanceVal);
        summary.setLedgerAdvanceDepositsBalance(folioGlAdvanceVal);

        // 11. Property-wide general ledger balance for Account 1100 (Guest AR)
        BigDecimal propertyGlAr = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.debit_amount - jl.credit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON jl.journal_entry_id = je.id
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE a.account_code = '1100'
                  AND je.status = 'POSTED'
                  AND jl.property_id = ?
                """,
                BigDecimal.class,
                folio.getPropertyId()
        );
        summary.setPropertyLedgerGuestArBalance(propertyGlAr != null ? propertyGlAr.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));

        // 12. Property-wide general ledger balance for Account 2100 (Advance Deposits Liability)
        BigDecimal propertyGlAdvance = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.credit_amount - jl.debit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON jl.journal_entry_id = je.id
                JOIN finance_accounts a ON jl.account_id = a.id
                WHERE a.account_code = '2100'
                  AND je.status = 'POSTED'
                  AND jl.property_id = ?
                """,
                BigDecimal.class,
                folio.getPropertyId()
        );
        summary.setPropertyLedgerAdvanceDepositsBalance(propertyGlAdvance != null ? propertyGlAdvance.setScale(2, RoundingMode.HALF_UP) : BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP));

        // 13. Sub-ledger reconciliation status for this specific folio
        // A single folio matching its own subledger does NOT imply the whole property ledger reconciles.
        boolean folioReconciled = summary.getActualOutstandingReceivable().compareTo(summary.getFolioLedgerGuestArBalance()) == 0
                && summary.getUnappliedDepositLiability().compareTo(summary.getFolioLedgerAdvanceDepositsBalance()) == 0;
        summary.setFolioSubledgerReconciled(folioReconciled);
        summary.setLedgerReconciled(folioReconciled);

        // 14. Property-wide general ledger balanced check (all posted entries debits == credits)
        BigDecimal propertyUnbalancedLines = jdbcTemplate.queryForObject("""
                SELECT COALESCE(SUM(jl.debit_amount) - SUM(jl.credit_amount), 0.00)
                FROM finance_journal_lines jl
                JOIN finance_journal_entries je ON jl.journal_entry_id = je.id
                WHERE je.status = 'POSTED'
                  AND jl.property_id = ?
                """,
                BigDecimal.class,
                folio.getPropertyId()
        );
        boolean propertyReconciled = (propertyUnbalancedLines != null && propertyUnbalancedLines.compareTo(BigDecimal.ZERO) == 0);
        summary.setPropertyLedgerReconciled(propertyReconciled);

        summary.setGeneratedAt(Instant.now());

        return summary;
    }

    private List<EarnedAccommodationChargeResponse> mapChargeResponses(List<GuestEarnedAccommodationCharge> charges) {
        List<EarnedAccommodationChargeResponse> responses = new ArrayList<>(charges.size());
        for (GuestEarnedAccommodationCharge c : charges) {
            String roomNumber = roomRepository.findById(c.getRoomId())
                    .map(Room::getRoomNumber)
                    .orElse("UNKNOWN");
            String debitCode = jdbcTemplate.queryForObject(
                    "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, c.getDebitAccountId()
            );
            String creditCode = jdbcTemplate.queryForObject(
                    "SELECT account_code FROM finance_accounts WHERE id = ?", String.class, c.getCreditAccountId()
            );
            String journalNumber = jdbcTemplate.queryForObject(
                    "SELECT entry_number FROM finance_journal_entries WHERE id = ?", String.class, c.getJournalEntryId()
            );
            responses.add(chargeMapper.toResponse(c, roomNumber, debitCode, creditCode, journalNumber));
        }
        return responses;
    }

    private UUID findOpenAccountingPeriod(UUID propertyId, LocalDate date) {
        String sql = """
                SELECT id FROM finance_accounting_periods
                WHERE property_id = ? AND status = 'OPEN'
                  AND ? >= start_date AND ? <= end_date
                ORDER BY period_number ASC LIMIT 1;
                """;
        List<UUID> periods = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                propertyId, Date.valueOf(date), Date.valueOf(date)
        );
        if (periods.isEmpty()) {
            throw new BusinessValidationException("No OPEN accounting period found for property " + propertyId + " on " + date);
        }
        return periods.get(0);
    }

    private UUID findPostingAccount(UUID propertyId, String accountCode) {
        String sql = """
                SELECT id FROM finance_accounts
                WHERE property_id = ? AND account_code = ?
                  AND is_active = TRUE AND is_allow_posting = TRUE;
                """;
        List<UUID> accounts = jdbcTemplate.query(
                sql,
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                propertyId, accountCode
        );
        if (accounts.isEmpty()) {
            throw new BusinessValidationException("Active posting account " + accountCode + " not found for property " + propertyId);
        }
        return accounts.get(0);
    }

    private void insertJournalEntryDraft(
            UUID journalEntryId, UUID propertyId, UUID periodId, String entryNumber,
            LocalDate date, String idempotencyKey, UUID chargeId, String actor,
            String folioNumber, String roomNumber
    ) {
        String sql = """
                INSERT INTO finance_journal_entries (
                    id, property_id, accounting_period_id, entry_number,
                    transaction_date, accounting_date, entry_type, status,
                    currency, description, reference, source_type, source_id,
                    idempotency_key, total_amount, created_by
                ) VALUES (
                    ?, ?, ?, ?,
                    ?, ?, 'STANDARD', 'DRAFT',
                    'INR', ?, ?, 'ROOM_CHARGE', ?,
                    ?, 0.00, ?
                );
                """;
        String description = "Earned Room Revenue - Room " + roomNumber + " - " + date + " (" + folioNumber + ")";
        jdbcTemplate.update(
                sql,
                journalEntryId, propertyId, periodId, entryNumber,
                Date.valueOf(date), Date.valueOf(date),
                description, folioNumber, chargeId,
                idempotencyKey, actor
        );
    }

    private void insertJournalLines(
            UUID propertyId, UUID journalEntryId, UUID debitAccountId, UUID creditAccountId,
            BigDecimal amount, GuestFolio folio, UUID reservationId, Room room, LocalDate serviceDate
    ) {
        String lineSql = """
                INSERT INTO finance_journal_lines (
                    id, property_id, journal_entry_id, account_id,
                    line_number, debit_amount, credit_amount, description,
                    reservation_id, guest_id, entity_type, entity_id
                ) VALUES (
                    gen_random_uuid(), ?, ?, ?,
                    ?, ?, ?, ?,
                    ?, ?, ?, ?
                );
                """;

        // Line 1: Debit Guest Accounts Receivable (1100)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, debitAccountId,
                1, amount, BigDecimal.ZERO, "Guest AR Room Charge - Room " + room.getRoomNumber() + " - " + serviceDate,
                reservationId, folio.getGuestId(), "FOLIO", folio.getId()
        );

        // Line 2: Credit Homestay Room Revenue (4000)
        jdbcTemplate.update(
                lineSql,
                propertyId, journalEntryId, creditAccountId,
                2, BigDecimal.ZERO, amount, "Room Revenue - Room " + room.getRoomNumber() + " - " + serviceDate,
                reservationId, folio.getGuestId(), "ROOM", room.getId()
        );
    }

    private void executePostJournalEntry(UUID journalEntryId, String actor) {
        jdbcTemplate.execute((java.sql.Connection conn) -> {
            try (java.sql.PreparedStatement ps = conn.prepareStatement("SELECT fn_post_journal_entry(?, ?)")) {
                ps.setObject(1, journalEntryId);
                ps.setString(2, actor);
                ps.execute();
            }
            return null;
        });
    }

    private String resolveCurrentActor() {
        return staffAuthorizationService.getCurrentPrincipal()
                .map(p -> p.staffUserId() != null ? p.staffUserId().toString() : p.email())
                .orElse("SYSTEM");
    }
}
