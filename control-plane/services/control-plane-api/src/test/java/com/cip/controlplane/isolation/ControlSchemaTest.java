package com.cip.controlplane.isolation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.PostgresIntegrationTest;
import com.cip.controlplane.support.PostgresTestDatabase;

/**
 * The control schema created by Liquibase at start-up (plan section 5) and the rights of {@code cp_app} on it.
 * Statements go straight to the database as {@code cp_app}, as if application validation were bypassed.
 *
 * <p>Spec 001, task T05: TS-001-13, TS-001-41.
 */
@Tag("isolation")
@SpringBootTest
class ControlSchemaTest extends PostgresIntegrationTest {

    private static final String CHECK_VIOLATION = "23514";
    private static final String VALUE_TOO_LONG = "22001";
    private static final String UNIQUE_VIOLATION = "23505";
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @BeforeEach
    void emptyControlTables() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
    }

    @Test
    @DisplayName("T05 / 002-T01 Liquibase creates the control tables at start-up, owned by cp_migrator")
    void controlTablesExist() throws SQLException {
        List<String> tables = new ArrayList<>();
        try (Connection c = PostgresTestDatabase.connectAs("cp_app");
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT tablename || ':' || tableowner FROM pg_tables "
                        + "WHERE schemaname = 'control' AND tablename NOT LIKE 'databasechangelog%' ORDER BY 1")) {
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
        }
        assertThat(tables).containsExactly(
                "audit_events:cp_migrator",
                "idempotency_keys:cp_migrator",
                "jobs:cp_migrator",
                "migration_wave_tenants:cp_migrator",
                "migration_waves:cp_migrator",
                "provisioning_job_steps:cp_migrator",
                "tenant_identity:cp_migrator",
                "tenant_schema_versions:cp_migrator",
                "tenant_status_history:cp_migrator",
                "tenants:cp_migrator");
    }

    // ----- TS-001-13: database constraints -----

    @Test
    @DisplayName("TS-001-13 a valid tenant row is accepted")
    void validTenantAccepted() {
        assertThatCode(() -> insertTenant("acme-labs")).doesNotThrowAnyException();
    }

    @ParameterizedTest(name = "TS-001-13 bad slug \"{0}\" is refused")
    @ValueSource(strings = {"ab", "abcdefghijklmnopqrstuvwxyz012345", "Acme", "1acme", "-acme", "acme-", "ac--me",
            "ac_me", "ac me", "acmé", ""})
    @DisplayName("TS-001-13 database refuses a bad slug")
    void badSlugRefused(String slug) {
        // Too long fails on the column length (22001), everything else on the CHECK (23514).
        assertThatThrownBy(() -> insertTenant(slug)).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getSQLState()).isIn(CHECK_VIOLATION, VALUE_TOO_LONG));
    }

    @Test
    @DisplayName("TS-001-13 database refuses a duplicate slug")
    void duplicateSlugRefused() throws SQLException {
        insertTenant("acme-labs");
        assertSqlState(UNIQUE_VIOLATION, () -> insertTenant("acme-labs"));
    }

    @Test
    @DisplayName("TS-001-13 database refuses a duplicate schema, role, realm or subdomain name")
    void duplicateDerivedNameRefused() throws SQLException {
        insertTenant("acme-labs");
        // A different slug cannot carry another tenant's derived names: the derivation CHECK refuses it first.
        assertSqlState(CHECK_VIOLATION, () -> insertTenant(UUID.randomUUID(), "other",
                "tenant_acme_labs", "tenant_acme_labs_rw", "t-acme-labs", "acme-labs", "ACTIVE"));
    }

    @Test
    @DisplayName("TS-001-13 database refuses derived names that do not match the slug")
    void mismatchedDerivedNamesRefused() {
        assertSqlState(CHECK_VIOLATION, () -> insertTenant(UUID.randomUUID(), "acme-labs",
                "tenant_acme", "tenant_acme_labs_rw", "t-acme-labs", "acme-labs", "REQUESTED"));
        assertSqlState(CHECK_VIOLATION, () -> insertTenant(UUID.randomUUID(), "acme-labs",
                "tenant_acme_labs", "acme_rw", "t-acme-labs", "acme-labs", "REQUESTED"));
        assertSqlState(CHECK_VIOLATION, () -> insertTenant(UUID.randomUUID(), "acme-labs",
                "tenant_acme_labs", "tenant_acme_labs_rw", "acme-labs", "acme-labs", "REQUESTED"));
        assertSqlState(CHECK_VIOLATION, () -> insertTenant(UUID.randomUUID(), "acme-labs",
                "tenant_acme_labs", "tenant_acme_labs_rw", "t-acme-labs", "acme", "REQUESTED"));
    }

    @Test
    @DisplayName("TS-001-13 database refuses an unknown status")
    void unknownStatusRefused() {
        assertSqlState(CHECK_VIOLATION, () -> insertTenant(UUID.randomUUID(), "acme-labs",
                "tenant_acme_labs", "tenant_acme_labs_rw", "t-acme-labs", "acme-labs", "DELETED"));
    }

    // ----- TS-001-41: append-only tables -----

    @ParameterizedTest(name = "TS-001-41 cp_app cannot UPDATE {0}")
    @ValueSource(strings = {"audit_events", "tenant_status_history"})
    @DisplayName("TS-001-41 cp_app cannot update append-only tables")
    void cpAppCannotUpdateAppendOnly(String table) throws SQLException {
        seedAppendOnlyRows();
        String column = table.equals("audit_events") ? "action" : "reason";
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAsCpApp("UPDATE control." + table + " SET " + column + " = 'x'"));
    }

    @ParameterizedTest(name = "TS-001-41 cp_app cannot DELETE from {0}")
    @ValueSource(strings = {"audit_events", "tenant_status_history"})
    @DisplayName("TS-001-41 cp_app cannot delete from append-only tables")
    void cpAppCannotDeleteAppendOnly(String table) throws SQLException {
        seedAppendOnlyRows();
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAsCpApp("DELETE FROM control." + table));
    }

    @ParameterizedTest(name = "TS-001-41 cp_app cannot TRUNCATE {0}")
    @ValueSource(strings = {"audit_events", "tenant_status_history"})
    @DisplayName("TS-001-41 cp_app cannot truncate append-only tables")
    void cpAppCannotTruncateAppendOnly(String table) {
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAsCpApp("TRUNCATE control." + table));
    }

    @Test
    @DisplayName("TS-001-41 cp_app can insert into and read append-only tables")
    void cpAppCanAppendAndRead() throws SQLException {
        seedAppendOnlyRows();
        assertThat(countAsCpApp("control.tenant_status_history")).isEqualTo(1);
        assertThat(countAsCpApp("control.audit_events")).isEqualTo(1);
    }

    // ----- Other cp_app rights (plan section 5) -----

    @Test
    @DisplayName("T05 cp_app can update a tenant but cannot delete one")
    void cpAppTenantRights() throws SQLException {
        UUID id = insertTenant("acme-labs");
        assertThatCode(() -> executeAsCpApp("UPDATE control.tenants SET status = 'PROVISIONING' WHERE id = '" + id + "'"))
                .doesNotThrowAnyException();
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAsCpApp("DELETE FROM control.tenants"));
    }

    @Test
    @DisplayName("T05 cp_app can write jobs but cannot delete them")
    void cpAppJobRights() throws SQLException {
        UUID tenant = insertTenant("acme-labs");
        assertThatCode(() -> executeAsCpApp("INSERT INTO control.jobs (id, type, tenant_id, status, run_after, created_at) "
                + "VALUES ('" + UUID.randomUUID() + "', 'PROVISION', '" + tenant + "', 'QUEUED', now(), now())"))
                .doesNotThrowAnyException();
        assertThatCode(() -> executeAsCpApp("UPDATE control.jobs SET status = 'RUNNING'")).doesNotThrowAnyException();
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAsCpApp("DELETE FROM control.jobs"));
    }

    @Test
    @DisplayName("T05 cp_app can insert, update and delete idempotency keys")
    void cpAppIdempotencyKeyRights() {
        assertThatCode(() -> {
            executeAsCpApp("INSERT INTO control.idempotency_keys (caller, key, request_hash, state, created_at, expires_at) "
                    + "VALUES ('crm-writer', 'k1', repeat('a', 64), 'IN_PROGRESS', now(), now() + interval '24 hours')");
            executeAsCpApp("UPDATE control.idempotency_keys SET state = 'DONE'");
            executeAsCpApp("DELETE FROM control.idempotency_keys WHERE expires_at < now()");
        }).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("T05 cp_app cannot read or change Liquibase tracking tables")
    void cpAppCannotTouchLiquibaseTables() {
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAsCpApp("SELECT count(*) FROM control.databasechangelog"));
        assertSqlState(INSUFFICIENT_PRIVILEGE, () -> executeAsCpApp("DELETE FROM control.databasechangeloglock"));
    }

    @Test
    @DisplayName("TS-001-42 dp_app cannot read the control tables created by Liquibase")
    void dpAppCannotReadControlTables() {
        for (String table : List.of("tenants", "tenant_status_history", "idempotency_keys", "jobs", "audit_events")) {
            assertSqlState(INSUFFICIENT_PRIVILEGE, () -> {
                try (Connection c = PostgresTestDatabase.connectAs("dp_app"); Statement s = c.createStatement()) {
                    s.execute("SELECT * FROM control." + table);
                }
            });
        }
    }

    // ----- helpers -----

    private static UUID insertTenant(String slug) throws SQLException {
        String schema = "tenant_" + slug.replace('-', '_');
        return insertTenant(UUID.randomUUID(), slug, schema, schema + "_rw", "t-" + slug, slug, "REQUESTED");
    }

    private static UUID insertTenant(UUID id, String slug, String schemaName, String dbRole, String realmName,
            String subdomain, String status) throws SQLException {
        String sql = "INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, "
                + "schema_name, db_role, realm_name, subdomain, created_at, created_by, updated_at) "
                + "VALUES (?, ?, 'Acme Labs', 'starter', 'admin@example.test', ?, ?, ?, ?, ?, now(), 'test', now())";
        try (Connection c = PostgresTestDatabase.connectAs("cp_app"); PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setObject(1, id);
            ps.setString(2, slug);
            ps.setString(3, status);
            ps.setString(4, schemaName);
            ps.setString(5, dbRole);
            ps.setString(6, realmName);
            ps.setString(7, subdomain);
            ps.executeUpdate();
        }
        return id;
    }

    private static void seedAppendOnlyRows() throws SQLException {
        UUID tenant = insertTenant("acme-labs");
        executeAsCpApp("INSERT INTO control.tenant_status_history (tenant_id, from_status, to_status, actor, at) "
                + "VALUES ('" + tenant + "', NULL, 'REQUESTED', 'test', now())");
        executeAsCpApp("INSERT INTO control.audit_events (id, occurred_at, actor, actor_realm, tenant_id, action, target, result) "
                + "VALUES ('" + UUID.randomUUID() + "', now(), 'test', 'platform', '" + tenant + "', 'tenant.create', "
                + "'tenant/" + tenant + "', 'SUCCESS')");
    }

    private static void executeAsCpApp(String sql) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAs("cp_app"); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static long countAsCpApp(String table) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAs("cp_app");
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery("SELECT count(*) FROM " + table)) {
            rs.next();
            return rs.getLong(1);
        }
    }

    private static void assertSqlState(String expected, org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
                .isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo(expected));
    }
}
