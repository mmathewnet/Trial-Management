package com.cip.controlplane.provisioning;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.support.MailpitTestServer;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * Provisioning with the worker running (FR-002-1, plan 002 sections 6 and 8).
 *
 * <p>Spec 002, task T05: TS-002-01 (AC-002-1, v1 part), TS-002-05 (AC-002-5), TS-002-16, TS-002-24, TS-002-30,
 * TS-002-31, TS-002-33.
 */
@Tag("acceptance")
// Closed after the class: its job worker / orchestrator must not keep running during other tests.
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = "cp.jobs.worker-enabled=true")
class ProvisioningTest extends KeycloakIntegrationTest {

    private static final String INSUFFICIENT_PRIVILEGE = "42501";

    @Autowired
    private TenantService tenantService;

    @BeforeEach
    void clean() throws SQLException {
        MailpitTestServer.deleteAll();
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    @AfterEach
    void dropTenants() {
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    // ----- TS-002-01 -----

    @Test
    @DisplayName("TS-002-01 provisioning makes a tenant ACTIVE with its schema, role, grants and the latest version")
    void provisionsTenant() {
        UUID id = provision("acme-labs");
        String schema = "tenant_acme_labs";
        String role = "tenant_acme_labs_rw";

        assertThat(TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + id + "'")).isEqualTo("SUCCEEDED");
        assertThat(TestDb.value("SELECT nspowner::regrole::text FROM pg_namespace WHERE nspname = '" + schema + "'"))
                .isEqualTo("cp_provisioner");
        assertThat(TestDb.rows("SELECT rolcanlogin FROM pg_roles WHERE rolname = '" + role + "'").get(0))
                .containsEntry("rolcanlogin", false);
        assertThat(privilege("has_schema_privilege('" + role + "', '" + schema + "', 'USAGE')")).isTrue();
        assertThat(privilege("has_schema_privilege('" + role + "', '" + schema + "', 'CREATE')")).isFalse();
        for (String p : List.of("SELECT", "INSERT", "UPDATE", "DELETE")) {
            assertThat(privilege("has_table_privilege('" + role + "', '" + schema + ".tenant_schema_info', '" + p + "')")).as(p).isTrue();
        }
        assertThat(TestDb.rows("SELECT m.inherit_option, m.set_option FROM pg_auth_members m JOIN pg_roles r ON r.oid = m.roleid "
                + "JOIN pg_roles u ON u.oid = m.member WHERE r.rolname = '" + role + "' AND u.rolname = 'dp_app'"))
                .containsExactly(Map.of("inherit_option", false, "set_option", true));
        assertThat(TestDb.rows("SELECT version, status FROM control.tenant_schema_versions WHERE tenant_id = '" + id + "'"))
                .containsExactly(Map.of("version", 1, "status", "CURRENT"));
        assertThat(TestDb.value("SELECT tag FROM " + schema + ".databasechangelog WHERE tag IS NOT NULL")).isEqualTo("v1");
        assertThat(TestDb.rows("SELECT from_status, to_status FROM control.tenant_status_history WHERE tenant_id = '" + id
                + "' ORDER BY id")).extracting(r -> r.get("from_status") + ">" + r.get("to_status"))
                .containsExactly("null>REQUESTED", "REQUESTED>PROVISIONING", "PROVISIONING>ACTIVE");
        // Spec 003 completes AC-002-1 (plan 002 D1): realm and invited first admin.
        assertThat(TestDb.value("SELECT status FROM control.provisioning_job_steps WHERE step = 'identity'")).isEqualTo("SUCCEEDED");
        assertThat(KeycloakTestServer.adminRead("/admin/realms/t-acme-labs").get("enabled").asBoolean()).isTrue();
        assertThat(MailpitTestServer.messagesTo("acme-labs@example.test")).hasSize(1);
        assertThat(TestDb.rows("SELECT step FROM control.provisioning_job_steps ORDER BY position"))
                .extracting(r -> r.get("step")).containsExactly("validate", "create-schema", "create-role",
                        "migrate-schema", "reference-data", "identity", "activate");
    }

    // ----- TS-002-05, TS-002-30, TS-002-31, TS-002-33 -----

    @Test
    @DisplayName("TS-002-05 cp_app, dp_app and the tenant role cannot create, alter or drop tables in a tenant schema")
    void noDdlForRuntimeRoles() {
        provision("acme-labs");
        String s = "tenant_acme_labs";

        refused(() -> exec("cp_app", null, "CREATE TABLE " + s + ".x (id int)"));
        refused(() -> exec("dp_app", null, "CREATE TABLE " + s + ".x (id int)"));
        refused(() -> exec("dp_app", s + "_rw", "CREATE TABLE " + s + ".x (id int)"));
        refused(() -> exec("dp_app", s + "_rw", "ALTER TABLE " + s + ".tenant_schema_info ADD COLUMN extra int"));
        refused(() -> exec("dp_app", s + "_rw", "DROP TABLE " + s + ".tenant_schema_info"));
    }

    @Test
    @DisplayName("TS-002-30 dp_app alone reads nothing; under the tenant role it reads its data but not Liquibase's tables")
    void dataPlaneNeedsTenantRole() throws SQLException {
        provision("acme-labs");
        String s = "tenant_acme_labs";

        refused(() -> exec("dp_app", null, "SELECT * FROM " + s + ".tenant_schema_info"));
        exec("dp_app", s + "_rw", "SELECT * FROM " + s + ".tenant_schema_info");
        refused(() -> exec("dp_app", s + "_rw", "SELECT * FROM " + s + ".databasechangelog"));
    }

    @Test
    @DisplayName("TS-002-31 under tenant A's role, tenant B's schema is refused")
    void crossTenantRefused() {
        provision("alpha-labs");
        provision("beta-labs");

        refused(() -> exec("dp_app", "tenant_alpha_labs_rw", "SELECT * FROM tenant_beta_labs.tenant_schema_info"));
        refused(() -> exec("dp_app", "tenant_beta_labs_rw", "INSERT INTO tenant_alpha_labs.tenant_schema_info VALUES (1, now())"));
    }

    @Test
    @DisplayName("TS-002-33 nothing granted to PUBLIC; cp_app has no privilege on a tenant schema")
    void noPublicAndNoControlPlaneAccess() {
        provision("acme-labs");
        String s = "tenant_acme_labs";

        assertThat(TestDb.count("pg_namespace n CROSS JOIN LATERAL aclexplode(n.nspacl) a WHERE n.nspname = '" + s
                + "' AND a.grantee = 0")).isZero();
        assertThat(TestDb.count("pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace CROSS JOIN LATERAL "
                + "aclexplode(c.relacl) a WHERE n.nspname = '" + s + "' AND a.grantee = 0")).isZero();
        assertThat(privilege("has_schema_privilege('cp_app', '" + s + "', 'USAGE')")).isFalse();
        assertThat(privilege("has_table_privilege('cp_app', '" + s + ".tenant_schema_info', 'SELECT')")).isFalse();
    }

    // ----- TS-002-24 -----

    @Test
    @DisplayName("TS-002-24 a failing step stores, returns and logs its error with <schema> instead of the schema name")
    void failureIsRedacted() {
        // A schema owned by someone else: cp_provisioner may not change its rights, so step create-schema fails every attempt.
        TestDb.execute("CREATE SCHEMA tenant_broken_labs");
        UUID id = tenantService.create(new CreateTenantCommand("broken-labs", "Broken", "growth", "b@example.test")).tenantId();

        await(() -> "FAILED".equals(TestDb.value("SELECT status FROM control.tenants WHERE id = '" + id + "'")), "tenant FAILED");
        Map<String, Object> step = TestDb.rows("SELECT step, attempts, error FROM control.provisioning_job_steps "
                + "WHERE status = 'FAILED'").get(0);
        assertThat(step).containsEntry("step", "create-schema").containsEntry("attempts", 4);
        assertThat((String) step.get("error")).contains("<schema>").doesNotContain("tenant_broken_labs").contains("42501");
        assertThat((String) TestDb.value("SELECT last_error FROM control.jobs")).doesNotContain("tenant_broken_labs");
        assertThat((String) TestDb.value("SELECT reason FROM control.tenant_status_history WHERE to_status = 'FAILED'"))
                .startsWith("Provisioning failed:").doesNotContain("tenant_broken_labs");
    }

    // ----- helpers -----

    private UUID provision(String slug) {
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Tenant " + slug, "growth", slug + "@example.test")).tenantId();
        // The job ends after the tenant is ACTIVE (the invite is sent last), so wait for both.
        await(() -> "ACTIVE".equals(TestDb.value("SELECT status FROM control.tenants WHERE id = '" + id + "'"))
                && "SUCCEEDED".equals(TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + id + "'")),
                "tenant " + slug + " provisioned");
        return id;
    }

    private static boolean privilege(String expression) {
        return Boolean.TRUE.equals(TestDb.value("SELECT " + expression));
    }

    private static void exec(String login, String tenantRole, String sql) throws SQLException {
        try (Connection c = PostgresTestDatabase.connectAs(login)) {
            c.setAutoCommit(false);
            try (Statement s = c.createStatement()) {
                if (tenantRole != null) {
                    s.execute("SET LOCAL ROLE " + tenantRole);
                }
                s.execute(sql);
            } finally {
                c.rollback();
            }
        }
    }

    private static void refused(ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(SQLException.class,
                e -> assertThat(e.getSQLState()).isEqualTo(INSUFFICIENT_PRIVILEGE));
    }

    private static void await(BooleanSupplier condition, String what) {
        Instant deadline = Instant.now().plusSeconds(60);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        throw new AssertionError("Timed out waiting for " + what);
    }
}
