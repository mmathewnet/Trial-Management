package com.cip.controlplane.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.job.application.JobContext;
import com.cip.controlplane.job.application.StepHandler;
import com.cip.controlplane.provisioning.application.ProvisioningJob;
import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.MailpitTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Identity in provisioning (spec 003, plan D4, D5): realm, first admin and the one-time invite.
 *
 * <p>Spec 003, task T04: TS-003-01 (AC-003-1), TS-003-11, TS-003-13, TS-003-18, TS-003-19 (part).
 */
@Tag("acceptance")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(properties = "cp.jobs.worker-enabled=true")
class IdentityProvisioningTest extends KeycloakIntegrationTest {

    @Autowired
    private TenantService tenantService;

    @Autowired
    private ProvisioningJob provisioning;

    @Autowired
    private io.micrometer.core.instrument.MeterRegistry meters;

    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void clean() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
        MailpitTestServer.deleteAll();
    }

    @AfterEach
    void drop() {
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    // ----- TS-003-01 -----

    @Test
    @DisplayName("TS-003-01 a provisioned tenant has its realm, client, role and an invited first admin")
    void provisionedTenantHasIdentity() {
        UUID id = provision("id-labs", "admin@id-labs.example");

        assertThat(KeycloakTestServer.adminRead("/admin/realms/t-id-labs").get("enabled").asBoolean()).isTrue();
        assertThat(KeycloakTestServer.adminRead("/admin/realms/t-id-labs/clients?clientId=data-plane-web")).hasSize(1);
        assertThat(KeycloakTestServer.adminRead("/admin/realms/t-id-labs/roles/tenant-admin").get("name").asString())
                .isEqualTo("tenant-admin");

        JsonNode users = KeycloakTestServer.adminRead("/admin/realms/t-id-labs/users?exact=true&email=admin@id-labs.example");
        assertThat(users).hasSize(1);
        JsonNode admin = users.get(0);
        assertThat(strings(admin.get("requiredActions"))).contains("UPDATE_PASSWORD");
        assertThat(strings(KeycloakTestServer.adminRead("/admin/realms/t-id-labs/users/" + admin.get("id").asString()
                + "/role-mappings/realm"), "name")).contains("tenant-admin");

        List<MailpitTestServer.Message> invites = MailpitTestServer.messagesTo("admin@id-labs.example");
        assertThat(invites).hasSize(1);
        assertThat(invites.get(0).text()).contains("/realms/t-id-labs/login-actions/action-token");

        Map<String, Object> identity = TestDb.rows("SELECT * FROM control.tenant_identity WHERE tenant_id = '" + id + "'").get(0);
        assertThat(identity).containsEntry("realm_template_version", 1).containsEntry("first_admin_user_id",
                UUID.fromString(admin.get("id").asString()));
        assertThat(identity.get("invite_sent_at")).isNotNull();
        assertThat(TestDb.value("SELECT status FROM control.provisioning_job_steps WHERE step = 'identity'")).isEqualTo("SUCCEEDED");
    }

    @Test
    @DisplayName("TS-003-01 the invite link is valid for 72 hours")
    void inviteLifespan() {
        provision("ttl-labs", "admin@ttl-labs.example");

        String text = MailpitTestServer.messagesTo("admin@ttl-labs.example").get(0).text();
        String link = text.lines().filter(l -> l.contains("action-token?key=")).findFirst().orElseThrow().trim();
        String key = link.substring(link.indexOf("key=") + 4).split("[&\\s]")[0];
        JsonNode payload = json.readTree(Base64.getUrlDecoder().decode(key.split("\\.")[1]));
        long lifespan = payload.get("exp").asLong() - payload.get("iat").asLong();
        assertThat(lifespan).isBetween(72L * 3600 - 60, 72L * 3600 + 60);
    }

    // ----- TS-003-11, TS-003-13 -----

    @Test
    @DisplayName("TS-003-11 running step activate again sends no second invite")
    void inviteOnce() {
        UUID id = provision("once-labs", "admin@once-labs.example");
        StepHandler activate = provisioning.steps().stream().filter(s -> s.name().equals("activate")).findFirst().orElseThrow();

        activate.run(new JobContext(UUID.randomUUID(), "PROVISION", id, Map.of(), 1));

        assertThat(MailpitTestServer.messagesTo("admin@once-labs.example")).hasSize(1);
    }

    @Test
    @DisplayName("TS-003-13 the first admin's token carries tenant_id, tenant_slug, roles and a 5-minute lifetime")
    void tokenClaims() {
        UUID id = provision("claim-labs", "admin@claim-labs.example");

        String token = KeycloakTestServer.signInAsFirstAdmin("t-claim-labs", "admin@claim-labs.example");

        JsonNode claims = json.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[1]));
        assertThat(claims.get("tenant_id").asString()).isEqualTo(id.toString());
        assertThat(claims.get("tenant_slug").asString()).isEqualTo("claim-labs");
        assertThat(strings(claims.get("roles"))).contains("tenant-admin");
        assertThat(claims.get("iss").asString()).endsWith("/realms/t-claim-labs");
        assertThat(claims.get("exp").asLong() - claims.get("iat").asLong()).isEqualTo(300);
    }

    // ----- TS-003-18, TS-003-19 -----

    @Test
    @DisplayName("TS-003-18 if the mail server cannot be reached, the invite fails and is not recorded as sent")
    void inviteFailureNotRecorded() {
        UUID id = tenantService.create(new CreateTenantCommand("mail-labs", "Mail", "growth", "admin@mail-labs.example")).tenantId();
        // Let the worker finish (it sends the invite), then pretend the invite was never sent and break the mail server.
        await(() -> "SUCCEEDED".equals(jobStatus(id)), "job finished");
        TestDb.execute("UPDATE control.tenant_identity SET invite_sent_at = NULL WHERE tenant_id = '" + id + "'");
        // A mail server that refuses connections at once; read back so the change is in place before the invite.
        KeycloakTestServer.adminWrite("/admin/realms/t-mail-labs", Map.of("smtpServer",
                Map.of("host", "127.0.0.1", "port", "1", "from", "no-reply@cip.test")));
        await(() -> "1".equals(KeycloakTestServer.adminRead("/admin/realms/t-mail-labs").path("smtpServer").path("port").asString()),
                "mail server changed");
        StepHandler activate = provisioning.steps().stream().filter(s -> s.name().equals("activate")).findFirst().orElseThrow();
        double failedBefore = failedInvites();

        assertThatThrownBy(() -> activate.run(new JobContext(UUID.randomUUID(), "PROVISION", id, Map.of(), 1)))
                .isInstanceOf(RuntimeException.class);
        assertThat(TestDb.value("SELECT invite_sent_at FROM control.tenant_identity WHERE tenant_id = '" + id + "'")).isNull();
        // TS-003-40: failed invites are counted (alert on cp_identity_invites_total{result="failed"}).
        assertThat(failedInvites()).isEqualTo(failedBefore + 1);
    }

    @Test
    @DisplayName("TS-003-19 realm creation and the invite are audited; no email address in the audit log")
    void audited() {
        UUID id = provision("audit-labs", "admin@audit-labs.example");

        assertThat(TestDb.rows("SELECT action FROM control.audit_events WHERE tenant_id = '" + id + "' AND action LIKE 'identity.%' ORDER BY occurred_at"))
                .extracting(r -> r.get("action")).containsExactly("identity.realm.create", "identity.invite.send");
        assertThat(TestDb.count("control.audit_events WHERE coalesce(before::text, '') || coalesce(after::text, '') || target LIKE '%audit-labs.example%'"))
                .isZero();
    }

    // ----- helpers -----

    private double failedInvites() {
        var counter = meters.find("cp.identity.invites").tag("result", "failed").counter();
        return counter == null ? 0 : counter.count();
    }

    private UUID provision(String slug, String email) {
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Tenant " + slug, "growth", email)).tenantId();
        await(() -> "ACTIVE".equals(TestDb.value("SELECT status FROM control.tenants WHERE id = '" + id + "'"))
                && "SUCCEEDED".equals(jobStatus(id)), slug + " provisioned");
        return id;
    }

    private static String jobStatus(UUID tenant) {
        return (String) TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + tenant + "' ORDER BY created_at DESC LIMIT 1");
    }

    private static List<String> strings(JsonNode array) {
        List<String> out = new ArrayList<>();
        if (array != null) {
            array.forEach(n -> out.add(n.asString()));
        }
        return out;
    }

    private static List<String> strings(JsonNode array, String field) {
        List<String> out = new ArrayList<>();
        array.forEach(n -> out.add(n.get(field).asString()));
        return out;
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
