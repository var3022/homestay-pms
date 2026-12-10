package com.homestay.pms_backend.security;

import com.homestay.pms_backend.test.IsolatedDatabaseTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verify CURRENT least-privilege boundaries on the combined V1-V37 disposable schema.
 * This does not grant privileged access or alter audit records.
 */
@IsolatedDatabaseTest
class CombinedRuntimePermissionIntegrationTest {

    @Autowired private JdbcTemplate runtimeJdbc;

    @Test
    void runtimeMayNotDirectlyWriteFinanceAudit() {
        assertThat(runtimeJdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'finance_audit_events', 'INSERT')",
                Boolean.class)).isFalse();
        assertThat(runtimeJdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'finance_audit_events', 'UPDATE')",
                Boolean.class)).isFalse();
        assertThat(runtimeJdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'finance_audit_events', 'DELETE')",
                Boolean.class)).isFalse();
    }

    @Test
    void runtimeMayNotRewriteSecurityAudit() {
        assertThat(runtimeJdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'staff_security_audit_events', 'UPDATE')",
                Boolean.class)).isFalse();
        assertThat(runtimeJdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'staff_security_audit_events', 'DELETE')",
                Boolean.class)).isFalse();
    }

    @Test
    void runtimeHasNoMigrationMetadataPrivileges() {
        assertThat(runtimeJdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'flyway_schema_history', 'SELECT')",
                Boolean.class)).isFalse();
    }

    @Test
    void runtimeCannotEditOtherPeopleCredentials() {
        assertThat(runtimeJdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'staff_refresh_tokens', 'SELECT')",
                Boolean.class)).isFalse();
        assertThat(runtimeJdbc.queryForObject(
                "SELECT has_table_privilege(current_user, 'staff_refresh_tokens', 'UPDATE')",
                Boolean.class)).isFalse();
    }

    @Test
    void financeAuditDirectInsertIsDeniedEvenWhenUsingSql() {
        assertThatThrownBy(() -> runtimeJdbc.update(
                "INSERT INTO finance_audit_events (property_id, event_type, aggregate_type, aggregate_id, payload, performed_by) " +
                "VALUES (gen_random_uuid(), 'TEST_FORBIDDEN', 'TEST', gen_random_uuid(), '{}'::jsonb, 'test')"))
                .isInstanceOf(DataAccessException.class)
                .hasRootCauseInstanceOf(org.postgresql.util.PSQLException.class);
    }
}
