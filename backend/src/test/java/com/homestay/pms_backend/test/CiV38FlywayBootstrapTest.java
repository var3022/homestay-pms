package com.homestay.pms_backend.test;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** GitHub Actions V38 disposable database bootstrap; never run on persistent data. */
class CiV38FlywayBootstrapTest {
    @Test
    void migrateOnlyExplicitlyNamedDisposableDatabase() {
        assumeTrue("true".equals(System.getenv("CI_V38_DB_BOOTSTRAP")),
                "V38 bootstrap must be explicitly enabled in isolated CI");
        String url = System.getenv("TEST_FLYWAY_URL");
        assertEquals("jdbc:postgresql://127.0.0.1:5433/v7_disposable_db", url,
                "Refuse any other Flyway destination");
        String password = System.getenv("TEST_FLYWAY_PASSWORD");
        assertTrue(password != null && !password.isBlank(), "Dedicated migration password required");
        Flyway flyway = Flyway.configure()
                .dataSource(url, "pms_admin", password)
                .locations("classpath:db/migration")
                .cleanDisabled(true)
                .load();
        var result = flyway.migrate();
        assertTrue(result.success, "V38 disposable migration must succeed");
        assertEquals("47", flyway.info().current().getVersion().getVersion(),
                "All V1-V47 migrations must be installed on the isolated refund branch");
    }
}
