package com.cip.controlplane.isolation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;

/**
 * Control tables added by spec 002 (plan 002 section 5) and the rights on them.
 *
 * <p>Spec 002, task T01: schema and grant tests, TS-002-32 (part), one-active-job and one-active-wave indexes
 * (supports AC-002-4).
 */
@Tag("isolation")
@SpringBootTest
class ProvisioningSchemaTest extends PostgresIntegrationTest {

    private static final String UNIQUE_VIOLATION = "23505";
    private static final String INSUFFICIENT_PRIVILEGE = "42501";
    private static final List<String> NEW_TABLES = List.of("provisioning_job_steps", "tenant_schema_versions",
            "migration_waves", "migration_wave_tenants");

    private UUID tenant;

    @BeforeEach
    void freshState() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        tenant = UUID.randomUUID();
        TestDb.execute("INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, "
                + "schema_name, db_role, realm_name, subdomain, created_at, created_by, updated_at) VALUES ('" + tenant
                + "', 'acme-labs', 'Acme Labs', 'growth', 'a@example.test', 'REQUESTED', 'tenant_acme_labs', "
                + "'tenant_acme_labs_rw', 't-acme-labs', 'acme-labs', now(), 'test', now())");
    }

    @Test
    @DisplayName("002-T01 jobs gain lease and step-list columns")
    void jobsColumns() {
        List<Map<String, Object>> columns = TestDb.rows("SELECT column_name, data_type FROM information_schema.columns "
                + "WHERE table_schema = 'control' AND table_name = 'jobs' AND column_name IN ('locked_by', 'lease_until', 'steps') "
                + "ORDER BY column_name");
        assertThat(columns).extracting(c -> c.get("column_name") + ":" + c.get("data_type"))
                .containsExactly("lease_until:timestamp with time zone", "locked_by:character varying", "steps:jsonb");
    }

    @Test
    @DisplayName("002-T01 a tenant can have only one QUEUED or RUNNING job (supports AC-002-4)")
    void oneActiveJobPerTenant() throws SQLException {
        insertJobAsCpApp("QUEUED");

        assertSqlState(UNIQUE_VIOLATION, () -> insertJobAsCpApp("QUEUED"));
        assertSqlState(UNIQUE_VIOLATION, () -> insertJobAsCpApp("RUNNING"));
    }

    @Test
    @DisplayName("002-T01 finished jobs do not block a new job for the same tenant")
    void finishedJobsDoNotBlock() throws SQLException {
        insertJobAsCpApp("SUCCEEDED");
        insertJobAsCpApp("FAILED");

        assertThatCode(() -> insertJobAsCpApp("QUEUED")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("002-T01 only one migration wave can be RUNNING or PAUSED")
    void oneActiveWave() throws SQLException {
        insertWaveAsCpApp("RUNNING");

        assertSqlState(UNIQUE_VIOLATION, () -> insertWaveAsCpApp("PAUSED"));
        assertThatCode(() -> insertWaveAsCpApp("COMPLETED")).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("002-T01 cp_app can insert, read and update the new tables")
    void cpAppWritesNewTables() {
        assertThatCode(() -> {
            UUID job = insertJobAsCpApp("QUEUED");
            UUID wave = insertWaveAsCpApp("RUNNING");
            executeAs("cp_app", "INSERT INTO control.provisioning_job_steps (job_id, step, position, status) VALUES ('"
                    + job + "', 'validate', 1, 'PENDING')");
            executeAs("cp_app", "UPDATE control.provisioning_job_steps SET status = 'RUNNING', attempts = 1");
            executeAs("cp_app", "INSERT INTO control.tenant_schema_versions (tenant_id, version, status, applied_at) "
                    + "VALUES ('" + tenant + "', 1, 'CURRENT', now())");
            executeAs("cp_app", "UPDATE control.tenant_schema_versions SET status = 'MIGRATING'");
            executeAs("cp_app", "INSERT INTO control.migration_wave_tenants (wave_id, tenant_id, batch, result) VALUES ('"
                    + wave + "', '" + tenant + "', 0, 'PENDING')");
            executeAs("cp_app", "UPDATE control.migration_wave_tenants SET result = 'RUNNING'");
            executeAs("cp_app", "SELECT count(*) FROM control.migration_waves");
        }).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "002-T01 cp_app cannot DELETE from {0}")
    @ValueSource(strings = {"provisioning_job_steps", "tenant_schema_versions", "migration_waves", "migration_wave_tenants"})
    @DisplayName("002-T01 cp_app cannot delete from the new tables")
    void cpAppCannotDelete(String table) {
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAs("cp_app", "DELETE FROM control." + table));
    }

    @Test
    @DisplayName("TS-002-32 cp_provisioner can neither read nor write any control table")
    void provisionerHasNoControlAccess() {
        List<String> tables = TestDb.rows("SELECT tablename FROM pg_tables WHERE schemaname = 'control'").stream()
                .map(r -> (String) r.get("tablename")).toList();
        assertThat(tables).containsAll(NEW_TABLES).contains("tenants", "jobs");
        for (String table : tables) {
            assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAs("cp_provisioner", "SELECT 1 FROM control." + table));
        }
        assertSqlState(INSUFFICIENT_PRIVILEGE,
                () -> executeAs("cp_provisioner", "UPDATE control.tenants SET status = 'ACTIVE'"));
    }

    @Test
    @DisplayName("002-T01 dp_app cannot read the new tables")
    void dataPlaneHasNoAccess() {
        for (String table : NEW_TABLES) {
            assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAs("dp_app", "SELECT 1 FROM control." + table));
        }
    }

    @Test
    @DisplayName("003-T02 cp_app can insert, read and update tenant_identity but not delete; others cannot read it")
    void tenantIdentityRights() {
        assertThatCode(() -> {
            executeAs("cp_app", "INSERT INTO control.tenant_identity (tenant_id, realm_template_version, created_at, updated_at) "
                    + "VALUES ('" + tenant + "', 1, now(), now())");
            executeAs("cp_app", "UPDATE control.tenant_identity SET invite_sent_at = now()");
            executeAs("cp_app", "SELECT * FROM control.tenant_identity");
        }).doesNotThrowAnyException();
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAs("cp_app", "DELETE FROM control.tenant_identity"));
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAs("dp_app", "SELECT 1 FROM control.tenant_identity"));
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAs("cp_provisioner", "SELECT 1 FROM control.tenant_identity"));
    }

    @Test
    @DisplayName("003-T02 a template version below 1 and an unknown tenant are refused")
    void tenantIdentityConstraints() {
        assertSqlState("23514", () -> executeAs("cp_app", "INSERT INTO control.tenant_identity (tenant_id, realm_template_version, "
                + "created_at, updated_at) VALUES ('" + tenant + "', 0, now(), now())"));
        assertSqlState("23503", () -> executeAs("cp_app", "INSERT INTO control.tenant_identity (tenant_id, realm_template_version, "
                + "created_at, updated_at) VALUES ('" + UUID.randomUUID() + "', 1, now(), now())"));
    }

    // ----- helpers -----

    private UUID insertJobAsCpApp(String status) throws SQLException {
        UUID id = UUID.randomUUID();
        executeAs("cp_app", "INSERT INTO control.jobs (id, type, tenant_id, status, run_after, created_at) VALUES ('"
                + id + "', 'PROVISION', '" + tenant + "', '" + status + "', now(), now())");
        return id;
    }

    private static UUID insertWaveAsCpApp(String status) throws SQLException {
        UUID id = UUID.randomUUID();
        executeAs("cp_app", "INSERT INTO control.migration_waves (id, target_version, status, created_by, created_at) "
                + "VALUES ('" + id + "', 2, '" + status + "', 'test', now())");
        return id;
    }

    private static void executeAs(String role, String sql) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAs(role); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static void assertSqlState(String expected, ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getSQLState()).isEqualTo(expected));
    }
}
