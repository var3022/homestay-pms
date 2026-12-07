package com.homestay.pms_backend.security.authorization;

import com.homestay.pms_backend.config.SecurityEnforcementProperties;
import com.homestay.pms_backend.entity.Property;
import com.homestay.pms_backend.exception.ResourceNotFoundException;
import com.homestay.pms_backend.repository.PropertyRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

import java.util.Objects;
import java.util.UUID;

/**
 * Property-scoped RBAC authorization guard for Read-Only Finance Reporting endpoints.
 * Enforces property existence (404), property assignment scope (404 when out-of-scope),
 * and StaffOperation.FINANCE_REPORT_READ permission (403 for RECEPTIONIST / VIEWER).
 */
@Component
public class FinanceReportingAuthorizationGuard {

    private static final Logger log = LoggerFactory.getLogger(FinanceReportingAuthorizationGuard.class);

    private final StaffAuthorizationService authorizationService;
    private final SecurityEnforcementProperties enforcementProperties;
    private final PropertyRepository propertyRepository;

    @Autowired
    public FinanceReportingAuthorizationGuard(
            StaffAuthorizationService authorizationService,
            SecurityEnforcementProperties enforcementProperties,
            PropertyRepository propertyRepository
    ) {
        this.authorizationService = Objects.requireNonNull(authorizationService, "StaffAuthorizationService must not be null");
        this.enforcementProperties = Objects.requireNonNull(enforcementProperties, "SecurityEnforcementProperties must not be null");
        this.propertyRepository = Objects.requireNonNull(propertyRepository, "PropertyRepository must not be null");
    }

    public Property requireFinanceReportRead(UUID propertyId) {
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        if (!enforcementProperties.isEnabled()) {
            return property;
        }

        if (!(authorizationService.isGlobalSuperAdmin() || authorizationService.isAssignedToProperty(propertyId))) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }

        if (!authorizationService.hasPropertyAccess(propertyId, StaffOperation.FINANCE_REPORT_READ)) {
            log.warn("Access denied: Staff principal lacks {} on property {}", StaffOperation.FINANCE_REPORT_READ, propertyId);
            throw new AccessDeniedException("Access is denied.");
        }

        return property;
    }
}
