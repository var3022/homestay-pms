package com.homestay.pms_backend.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Regression tests for production authentication fail-closed startup validation.
 * These tests use no network or database connections.
 */
class SecurityEnforcementPropertiesProductionTest {

    private SecurityEnforcementProperties properties(
            String profile, boolean enforcement, boolean authDataSource, boolean jwt) {
        MockEnvironment environment = new MockEnvironment()
                .withProperty("auth.datasource.enabled", Boolean.toString(authDataSource))
                .withProperty("jwt.enabled", Boolean.toString(jwt));
        environment.setActiveProfiles(profile);
        SecurityEnforcementProperties properties = new SecurityEnforcementProperties();
        properties.setEnvironment(environment);
        properties.setEnabled(enforcement);
        return properties;
    }

    @Test
    void prodMustRejectDisabledJwtEnforcement() {
        assertThrows(IllegalStateException.class,
                () -> properties("prod", false, true, true).validate());
    }

    @Test
    void productionAliasMustRejectDisabledAuthenticationDataSource() {
        assertThrows(IllegalStateException.class,
                () -> properties("production", true, false, true).validate());
    }

    @Test
    void prodMustRejectDisabledJwtService() {
        assertThrows(IllegalStateException.class,
                () -> properties("prod", true, true, false).validate());
    }

    @Test
    void prodAcceptsAllThreeRequiredAuthenticationControls() {
        assertDoesNotThrow(() -> properties("prod", true, true, true).validate());
    }

    @Test
    void enforcementOutsideProductionStillRequiresBothDependencies() {
        assertThrows(IllegalStateException.class,
                () -> properties("dev", true, true, false).validate());
        assertThrows(IllegalStateException.class,
                () -> properties("dev", true, false, true).validate());
    }
}
