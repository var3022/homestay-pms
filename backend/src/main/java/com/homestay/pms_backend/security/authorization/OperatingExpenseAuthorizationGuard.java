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
 * Property-scoped RBAC authorization guard for Finance Vendors and Operating Expenses.
 */
@Component
public class OperatingExpenseAuthorizationGuard {

    private static final Logger log = LoggerFactory.getLogger(OperatingExpenseAuthorizationGuard.class);

    private final StaffAuthorizationService authorizationService;
    private final SecurityEnforcementProperties enforcementProperties;
    private final PropertyRepository propertyRepository;

    @Autowired
    public OperatingExpenseAuthorizationGuard(
            StaffAuthorizationService authorizationService,
            SecurityEnforcementProperties enforcementProperties,
            PropertyRepository propertyRepository
    ) {
        this.authorizationService = Objects.requireNonNull(authorizationService, "StaffAuthorizationService must not be null");
        this.enforcementProperties = Objects.requireNonNull(enforcementProperties, "SecurityEnforcementProperties must not be null");
        this.propertyRepository = Objects.requireNonNull(propertyRepository, "PropertyRepository must not be null");
    }

    public Property requireExpenseRead(UUID propertyId) {
        return requirePropertyOperation(propertyId, StaffOperation.OPERATING_EXPENSE_READ);
    }

    public Property requireExpenseManage(UUID propertyId) {
        return requirePropertyOperation(propertyId, StaffOperation.OPERATING_EXPENSE_MANAGE);
    }

    public Property requireSupplierPaymentRead(UUID propertyId) {
        return requirePropertyOperation(propertyId, StaffOperation.SUPPLIER_PAYMENT_READ);
    }

    public Property requireSupplierPaymentManage(UUID propertyId) {
        return requirePropertyOperation(propertyId, StaffOperation.SUPPLIER_PAYMENT_MANAGE);
    }

    private Property requirePropertyOperation(UUID propertyId, StaffOperation operation) {
        Property property = propertyRepository.findById(propertyId)
                .orElseThrow(() -> new ResourceNotFoundException("Property not found with id: " + propertyId));

        if (!enforcementProperties.isEnabled()) {
            return property;
        }

        if (!(authorizationService.isGlobalSuperAdmin() || authorizationService.isAssignedToProperty(propertyId))) {
            throw new ResourceNotFoundException("Property not found with id: " + propertyId);
        }

        if (!authorizationService.hasPropertyAccess(propertyId, operation)) {
            log.warn("Access denied: Staff principal lacks {} on property {}", operation, propertyId);
            throw new AccessDeniedException("Access is denied.");
        }

        return property;
    }
}
