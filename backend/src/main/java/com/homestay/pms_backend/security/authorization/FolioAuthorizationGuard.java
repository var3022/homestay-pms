package com.homestay.pms_backend.security.authorization;

import com.homestay.pms_backend.config.SecurityEnforcementProperties;
import com.homestay.pms_backend.entity.GuestFolio;
import com.homestay.pms_backend.entity.Reservation;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.GuestFolioRepository;
import com.homestay.pms_backend.repository.PropertyRepository;
import com.homestay.pms_backend.repository.ReservationRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

/**
 * Property-scoped RBAC authorization guard for Guest Folio resources.
 */
@Component
public class FolioAuthorizationGuard {

    private static final Logger log = LoggerFactory.getLogger(FolioAuthorizationGuard.class);

    private final StaffAuthorizationService authorizationService;
    private final SecurityEnforcementProperties enforcementProperties;
    private final PropertyRepository propertyRepository;
    private final ReservationRepository reservationRepository;
    private final GuestFolioRepository guestFolioRepository;

    @Autowired
    public FolioAuthorizationGuard(
            StaffAuthorizationService authorizationService,
            SecurityEnforcementProperties enforcementProperties,
            PropertyRepository propertyRepository,
            ReservationRepository reservationRepository,
            GuestFolioRepository guestFolioRepository
    ) {
        this.authorizationService = Objects.requireNonNull(authorizationService, "StaffAuthorizationService must not be null");
        this.enforcementProperties = Objects.requireNonNull(enforcementProperties, "SecurityEnforcementProperties must not be null");
        this.propertyRepository = Objects.requireNonNull(propertyRepository, "PropertyRepository must not be null");
        this.reservationRepository = Objects.requireNonNull(reservationRepository, "ReservationRepository must not be null");
        this.guestFolioRepository = Objects.requireNonNull(guestFolioRepository, "GuestFolioRepository must not be null");
    }

    public boolean isEnforcementEnabled() {
        return enforcementProperties.isEnabled();
    }

    public boolean isPropertyInScope(UUID propertyId) {
        if (!isEnforcementEnabled()) {
            return true;
        }
        if (propertyId == null) {
            return false;
        }
        return authorizationService.isGlobalSuperAdmin() || authorizationService.isAssignedToProperty(propertyId);
    }

    public void requirePropertyAccess(UUID propertyId, StaffOperation operation) {
        if (!isEnforcementEnabled()) {
            return;
        }
        if (propertyId == null) {
            log.warn("Access denied: Target propertyId is null for operation {}", operation);
            throw new AccessDeniedException("Access is denied.");
        }
        if (!authorizationService.hasPropertyAccess(propertyId, operation)) {
            log.warn("Access denied: Staff principal lacks {} on property {}", operation, propertyId);
            throw new AccessDeniedException("Access is denied.");
        }
    }

    public void requireFolioRead(UUID propertyId) {
        requirePropertyAccess(propertyId, StaffOperation.FOLIO_READ);
    }

    public void requireFolioManage(UUID propertyId) {
        requirePropertyAccess(propertyId, StaffOperation.FOLIO_MANAGE);
    }

    public Reservation requireFolioReadForReservation(UUID reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + reservationId));

        if (isEnforcementEnabled()) {
            if (!isPropertyInScope(reservation.getPropertyId())) {
                throw new ResourceNotFoundException("Reservation not found with id: " + reservationId);
            }
            requirePropertyAccess(reservation.getPropertyId(), StaffOperation.FOLIO_READ);
        }

        return reservation;
    }

    public Reservation requireFolioManageForReservation(UUID reservationId) {
        Reservation reservation = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ResourceNotFoundException("Reservation not found with id: " + reservationId));

        if (isEnforcementEnabled()) {
            if (!isPropertyInScope(reservation.getPropertyId())) {
                throw new ResourceNotFoundException("Reservation not found with id: " + reservationId);
            }
            requirePropertyAccess(reservation.getPropertyId(), StaffOperation.FOLIO_MANAGE);
        }

        return reservation;
    }

    public GuestFolio requireFolioReadForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (isEnforcementEnabled()) {
            if (!isPropertyInScope(folio.getPropertyId())) {
                throw new ResourceNotFoundException("Folio not found with id: " + folioId);
            }
            requirePropertyAccess(folio.getPropertyId(), StaffOperation.FOLIO_READ);
        }

        return folio;
    }

    public GuestFolio requireFolioManageForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (isEnforcementEnabled()) {
            if (!isPropertyInScope(folio.getPropertyId())) {
                throw new ResourceNotFoundException("Folio not found with id: " + folioId);
            }
            requirePropertyAccess(folio.getPropertyId(), StaffOperation.FOLIO_MANAGE);
        }

        return folio;
    }

    public GuestFolio requirePaymentRecordForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (isEnforcementEnabled()) {
            if (!isPropertyInScope(folio.getPropertyId())) {
                throw new ResourceNotFoundException("Folio not found with id: " + folioId);
            }
            requirePropertyAccess(folio.getPropertyId(), StaffOperation.PAYMENT_RECORD);
        }

        return folio;
    }

    public GuestFolio requireEarnedChargePostForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (isEnforcementEnabled()) {
            if (!isPropertyInScope(folio.getPropertyId())) {
                throw new ResourceNotFoundException("Folio not found with id: " + folioId);
            }
            requirePropertyAccess(folio.getPropertyId(), StaffOperation.EARNED_CHARGE_POST);
        }

        return folio;
    }

    public GuestFolio requireDepositApplicationPostForFolio(UUID folioId) {
        GuestFolio folio = guestFolioRepository.findById(folioId)
                .orElseThrow(() -> new ResourceNotFoundException("Folio not found with id: " + folioId));

        if (isEnforcementEnabled()) {
            if (!isPropertyInScope(folio.getPropertyId())) {
                throw new ResourceNotFoundException("Folio not found with id: " + folioId);
            }
            requirePropertyAccess(folio.getPropertyId(), StaffOperation.DEPOSIT_APPLICATION_POST);
        }

        return folio;
    }
}
