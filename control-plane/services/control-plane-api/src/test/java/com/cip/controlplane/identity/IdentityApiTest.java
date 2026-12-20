package com.cip.controlplane.identity;

import static com.cip.controlplane.support.TestApi.TENANTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.MailpitTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

import tools.jackson.databind.JsonNode;

/**
 * Identity API: status, repair job and password reset (plan 003 D6, D12).
 *
 * <p>Spec 003, task T05: TS-003-14, TS-003-15, TS-003-16, TS-003-17, TS-003-19 (part).
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "cp.jobs.worker-enabled=true")
class IdentityApiTest extends KeycloakIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private TenantService tenantService;

    private TestApi api;
    private String admin;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
        MailpitTestServer.deleteAll();
        api = new TestApi(port);
        admin = KeycloakTestServer.platformUserToken("pa-user");
    }

    @AfterEach
    void tearDown() {
        api.close();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    // ----- TS-003-14 -----

    @Test
    @DisplayName("TS-003-14 repair recreates a deleted realm and resends the invite while it is unused")
    void repairRecreatesRealm() {
        UUID id = provision("fix-labs", "admin@fix-labs.example");
        KeycloakTestServer.deleteRealm("t-fix-labs");

        HttpResponse<String> response = api.post(TENANTS + "/" + id + "/identity:repair", admin, "{}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        UUID job = UUID.fromString(api.body(response).get("id").asString());
        await(() -> "SUCCEEDED".equals(TestDb.value("SELECT status FROM control.jobs WHERE id = '" + job + "'")), "repair job");
        assertThat(KeycloakTestServer.adminRead("/admin/realms/t-fix-labs").get("enabled").asBoolean()).isTrue();
        assertThat(KeycloakTestServer.adminRead("/admin/realms/t-fix-labs/users?exact=true&email=admin@fix-labs.example")).hasSize(1);
        assertThat(MailpitTestServer.messagesTo("admin@fix-labs.example")).hasSize(2);
    }

    @Test
    @DisplayName("TS-003-14 repair sends no invite once the first admin has set a password")
    void repairKeepsUsedInvite() {
        UUID id = provision("used-labs", "admin@used-labs.example");
        KeycloakTestServer.signInAsFirstAdmin("t-used-labs", "admin@used-labs.example");

        UUID job = UUID.fromString(api.body(api.post(TENANTS + "/" + id + "/identity:repair", admin, "{}")).get("id").asString());

        await(() -> "SUCCEEDED".equals(TestDb.value("SELECT status FROM control.jobs WHERE id = '" + job + "'")), "repair job");
        assertThat(MailpitTestServer.messagesTo("admin@used-labs.example")).hasSize(1);
        assertThat(TestDb.value("SELECT status FROM control.provisioning_job_steps WHERE job_id = '" + job + "' AND step = 'invite'"))
                .isEqualTo("SKIPPED");
    }

    // ----- TS-003-15 -----

    @Test
    @DisplayName("TS-003-15 repair of a tenant that is not active or suspended returns 409 invalid-transition")
    void repairNeedsLiveTenant() {
        for (String status : new String[] {"REQUESTED", "PROVISIONING", "FAILED"}) {
            UUID id = seedTenant("st-" + status.toLowerCase().substring(0, 4), status);
            HttpResponse<String> response = api.post(TENANTS + "/" + id + "/identity:repair", admin, "{}");
            api.assertProblem(response, 409, "invalid-transition");
            assertThat(api.body(response).get("currentStatus").asString()).isEqualTo(status);
        }
    }

    @Test
    @DisplayName("TS-003-15 repair while another job runs for the tenant returns 409 job-in-progress")
    void repairWhileBusy() {
        UUID id = seedTenant("busy-labs", "ACTIVE");
        TestDb.execute("INSERT INTO control.jobs (id, type, tenant_id, status, run_after, created_at) VALUES ('"
                + UUID.randomUUID() + "', 'PROVISION', '" + id + "', 'QUEUED', now() + interval '1 hour', now())");

        api.assertProblem(api.post(TENANTS + "/" + id + "/identity:repair", admin, "{}"), 409, "job-in-progress");
    }

    // ----- TS-003-16 -----

    @Test
    @DisplayName("TS-003-16 identity status shows template version, realm and invite status, and nothing internal")
    void status() {
        UUID id = provision("stat-labs", "admin@stat-labs.example");

        HttpResponse<String> response = api.get(TENANTS + "/" + id + "/identity", KeycloakTestServer.platformUserToken("ps-user"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode body = api.body(response);
        assertThat(body.get("templateVersion").asInt()).isEqualTo(1);
        assertThat(body.get("realmStatus").asString()).isEqualTo("PRESENT");
        assertThat(body.get("inviteSentAt").isNull()).isFalse();
        assertThat(body.get("firstAdminSetUp").asBoolean()).isFalse();
        assertThat(response.body()).doesNotContain("t-stat-labs", "admin@stat-labs.example", KeycloakTestServer.url());

        KeycloakTestServer.signInAsFirstAdmin("t-stat-labs", "admin@stat-labs.example");
        assertThat(api.body(api.get(TENANTS + "/" + id + "/identity", admin)).get("firstAdminSetUp").asBoolean()).isTrue();
        api.assertProblem(api.get(TENANTS + "/" + UUID.randomUUID() + "/identity", admin), 404, "not-found");
    }

    // ----- TS-003-17, TS-003-19 -----

    @Test
    @DisplayName("TS-003-17 / TS-003-19 reset-credentials sends a reset email and is audited; unknown user → 404")
    void resetCredentials() {
        UUID id = provision("reset-labs", "admin@reset-labs.example");
        String userId = KeycloakTestServer.adminRead("/admin/realms/t-reset-labs/users?exact=true&email=admin@reset-labs.example")
                .get(0).get("id").asString();

        HttpResponse<String> response = api.post(TENANTS + "/" + id + "/users/" + userId + ":reset-credentials", admin, "{}");

        assertThat(response.statusCode()).as(response.body()).isEqualTo(202);
        assertThat(MailpitTestServer.messagesTo("admin@reset-labs.example")).hasSize(2);
        api.assertProblem(api.post(TENANTS + "/" + id + "/users/" + UUID.randomUUID() + ":reset-credentials", admin, "{}"),
                404, "not-found");
        api.assertProblem(api.post(TENANTS + "/" + id + "/users/not-a-uuid:reset-credentials", admin, "{}"), 404, "not-found");

        api.post(TENANTS + "/" + id + "/identity:repair", admin, "{}");
        assertThat(TestDb.rows("SELECT action FROM control.audit_events WHERE tenant_id = '" + id
                + "' AND action IN ('identity.reset-credentials', 'identity.repair') ORDER BY occurred_at"))
                .extracting(r -> r.get("action")).containsExactly("identity.reset-credentials", "identity.repair");
        assertThat(TestDb.count("control.audit_events WHERE coalesce(after::text, '') || target LIKE '%reset-labs.example%'")).isZero();
    }

    @Test
    @DisplayName("003-T05 readers can see identity status; only Platform admin can repair or reset")
    void permissions() {
        UUID id = seedTenant("perm-labs", "ACTIVE");
        String support = KeycloakTestServer.platformUserToken("ps-user");

        api.assertProblem(api.post(TENANTS + "/" + id + "/identity:repair", support, "{}"), 403, "forbidden");
        api.assertProblem(api.post(TENANTS + "/" + id + "/users/" + UUID.randomUUID() + ":reset-credentials", support, "{}"),
                403, "forbidden");
        // Reading needs tenant:read only, which Platform support and crm-reader have.
        assertThat(api.get(TENANTS + "/" + id + "/identity", support).statusCode()).isEqualTo(200);
        assertThat(api.get(TENANTS + "/" + id + "/identity", KeycloakTestServer.clientToken("crm-reader")).statusCode()).isEqualTo(200);
    }

    // ----- helpers -----

    private UUID provision(String slug, String email) {
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Tenant " + slug, "growth", email)).tenantId();
        await(() -> "SUCCEEDED".equals(TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + id + "'")), slug + " provisioned");
        return id;
    }

    private static UUID seedTenant(String slug, String status) {
        UUID id = UUID.randomUUID();
        String schema = "tenant_" + slug.replace('-', '_');
        TestDb.execute("INSERT INTO control.tenants (id, slug, display_name, plan_code, first_admin_email, status, schema_name, "
                + "db_role, realm_name, subdomain, created_at, created_by, updated_at) VALUES ('" + id + "', '" + slug + "', 'Seed', "
                + "'growth', 'seed@example.test', '" + status + "', '" + schema + "', '" + schema + "_rw', 't-" + slug + "', '"
                + slug + "', now(), 'test', now())");
        return id;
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
