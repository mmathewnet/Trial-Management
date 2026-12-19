package com.cip.controlplane.isolation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.containers.Container.ExecResult;

import com.cip.controlplane.support.PostgresTestDatabase;

/**
 * Database grants set by {@code local/db/bootstrap.sql} (ADR-013). These tests block a release when they fail
 * (test spec section 10).
 *
 * <p>Spec 001, task T02: TS-001-40, TS-001-42, TS-001-44.
 */
@Tag("isolation")
class DatabaseGrantsTest {

    /** PostgreSQL SQLSTATE for "insufficient privilege". */
    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    private static final String CONTROL_PROBE = "control.grant_probe";
    private static final String TENANT_FIXTURE = "tenant_fixture";

    @BeforeAll
    static void createFixtures() throws SQLException {
        // A control table owned by cp_migrator, as Liquibase will create them (T05).
        execute("cp_migrator", "CREATE TABLE IF NOT EXISTS " + CONTROL_PROBE + " (id int)");
        // A tenant schema; real ones are created by spec 002.
        try (Connection c = PostgresTestDatabase.connectAsSuperuser(); Statement s = c.createStatement()) {
            s.execute("CREATE SCHEMA IF NOT EXISTS " + TENANT_FIXTURE);
            s.execute("CREATE TABLE IF NOT EXISTS " + TENANT_FIXTURE + ".study (id int)");
        }
    }

    @AfterAll
    static void dropFixtures() throws SQLException {
        execute("cp_migrator", "DROP TABLE IF EXISTS " + CONTROL_PROBE);
        try (Connection c = PostgresTestDatabase.connectAsSuperuser(); Statement s = c.createStatement()) {
            s.execute("DROP SCHEMA IF EXISTS " + TENANT_FIXTURE + " CASCADE");
        }
    }

    @Test
    @DisplayName("TS-001-40 cp_app cannot create a table in control")
    void cpAppCannotCreateTableInControl() {
        assertRefused("cp_app", "CREATE TABLE control.not_allowed (id int)");
    }

    @Test
    @DisplayName("TS-001-40 cp_app cannot alter a control table")
    void cpAppCannotAlterControlTable() {
        assertRefused("cp_app", "ALTER TABLE " + CONTROL_PROBE + " ADD COLUMN extra int");
    }

    @Test
    @DisplayName("TS-001-40 cp_app cannot drop a control table")
    void cpAppCannotDropControlTable() {
        assertRefused("cp_app", "DROP TABLE " + CONTROL_PROBE);
    }

    @Test
    @DisplayName("TS-001-42 dp_app can connect to ctms")
    void dpAppCanConnect() throws SQLException {
        assertThat(queryString("dp_app", "SELECT current_database()")).isEqualTo(PostgresTestDatabase.DATABASE);
    }

    @Test
    @DisplayName("TS-001-42 dp_app has no USAGE on schema control")
    void dpAppHasNoUsageOnControl() throws SQLException {
        assertThat(queryString("dp_app", "SELECT has_schema_privilege('control', 'USAGE')::text")).isEqualTo("false");
    }

    @Test
    @DisplayName("TS-001-42 dp_app cannot read any table in control")
    void dpAppCannotReadAnyControlTable() throws SQLException {
        List<String> tables = controlTables();
        assertThat(tables).contains(CONTROL_PROBE);
        for (String table : tables) {
            assertRefused("dp_app", "SELECT * FROM " + table);
        }
    }

    @Test
    @DisplayName("TS-001-44 cp_app cannot read a tenant schema")
    void cpAppCannotReadTenantSchema() {
        assertRefused("cp_app", "SELECT * FROM " + TENANT_FIXTURE + ".study");
    }

    @Test
    @DisplayName("TS-001-44 cp_app cannot create objects in a tenant schema")
    void cpAppCannotCreateInTenantSchema() {
        assertRefused("cp_app", "CREATE TABLE " + TENANT_FIXTURE + ".not_allowed (id int)");
    }

    @ParameterizedTest(name = "TS-001-44 {0} cannot create objects in public")
    @ValueSource(strings = {"cp_app", "cp_provisioner", "dp_app"})
    @DisplayName("TS-001-44 runtime and provisioning roles cannot create objects in public")
    void rolesCannotCreateInPublic(String role) {
        assertRefused(role, "CREATE TABLE public.not_allowed (id int)");
    }

    @ParameterizedTest(name = "T02 schema creation right of {0}")
    @ValueSource(strings = {"cp_app", "cp_provisioner", "dp_app"})
    @DisplayName("T02 only cp_provisioner may create schemas in ctms")
    void onlyProvisionerMayCreateSchemas(String role) throws SQLException {
        String canCreate = queryString(role, "SELECT has_database_privilege(current_database(), 'CREATE')::text");
        assertThat(canCreate).isEqualTo(role.equals("cp_provisioner") ? "true" : "false");
    }

    @Test
    @DisplayName("T02 cp_migrator owns schema control")
    void cpMigratorOwnsControl() throws SQLException {
        assertThat(queryString("cp_app", "SELECT nspowner::regrole::text FROM pg_namespace WHERE nspname = 'control'"))
                .isEqualTo("cp_migrator");
    }

    @Test
    @DisplayName("T02 bootstrap script is safe to run again")
    void bootstrapIsRerunnable() throws Exception {
        ExecResult result = PostgresTestDatabase.rerunBootstrap();

        assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        assertRefused("dp_app", "SELECT * FROM " + CONTROL_PROBE);
    }

    private static void assertRefused(String role, String sql) {
        assertThatThrownBy(() -> execute(role, sql))
                .as("%s: %s", role, sql)
                .isInstanceOfSatisfying(SQLException.class,
                        e -> assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
    }

    private static void execute(String role, String sql) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAs(role); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static String queryString(String role, String sql) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAs(role);
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static List<String> controlTables() throws SQLException {
        List<String> tables = new ArrayList<>();
        try (Connection c = PostgresTestDatabase.connectAsSuperuser();
                Statement s = c.createStatement();
                ResultSet rs = s.executeQuery(
                        "SELECT quote_ident(schemaname) || '.' || quote_ident(tablename) FROM pg_tables "
                                + "WHERE schemaname = 'control' ORDER BY tablename")) {
            while (rs.next()) {
                tables.add(rs.getString(1));
            }
        }
        return tables;
    }
}
