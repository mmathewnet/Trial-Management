package com.cip.controlplane.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.MailpitTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;

/**
 * The control plane's identity secrets ({@code cp-identity}'s password, the SMTP password, Keycloak's admin password)
 * appear in no API response and nowhere in the control schema. Logs are covered by the log scan (marker
 * {@code tsecret}, build.gradle.kts).
 *
 * <p>Spec 003, task T09: TS-003-36.
 */
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "cp.jobs.worker-enabled=true")
class IdentitySecretsTest extends KeycloakIntegrationTest {

    /** Configured but unused (no SMTP user, so Keycloak gets no password): it must still never be shown or stored. */
    private static final String SMTP_PASSWORD = KeycloakTestServer.randomSecret();

    @DynamicPropertySource
    static void smtpPassword(DynamicPropertyRegistry registry) {
        registry.add("cp.identity.smtp.password", () -> SMTP_PASSWORD);
    }

    @Value("${local.server.port}")
    private int port;

    private TestApi api;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
        MailpitTestServer.deleteAll();
        api = new TestApi(port);
    }

    @AfterEach
    void tearDown() {
        api.close();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    @Test
    @DisplayName("TS-003-36 no identity secret in API responses or in the control schema")
    void noSecretsShownOrStored() {
        String admin = KeycloakTestServer.platformUserToken("pa-user");
        UUID id = api.createTenant("secret-labs", "Secret Labs", "admin@secret-labs.example");
        awaitJob(id);
        UUID repair = UUID.fromString(api.body(api.post("/api/v1/tenants/" + id + "/identity:repair", admin, "{}")).get("id").asString());
        awaitJob(id);
        List<String> secrets = List.of(KeycloakTestServer.identityPassword(), SMTP_PASSWORD);

        for (String path : List.of("/api/v1/tenants/" + id, "/api/v1/tenants", "/api/v1/tenants/" + id + "/identity",
                "/api/v1/tenants/" + id + "/history", "/api/v1/jobs/" + repair, "/api/v1/migrations/status")) {
            HttpResponse<String> response = api.get(path, admin);
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            secrets.forEach(secret -> assertThat(response.body()).as(path).doesNotContain(secret));
        }

        List<Map<String, Object>> tables = TestDb.rows(
                "SELECT table_name FROM information_schema.tables WHERE table_schema = 'control' AND table_type = 'BASE TABLE'");
        assertThat(tables).isNotEmpty();
        for (Map<String, Object> table : tables) {
            String name = (String) table.get("table_name");
            for (String secret : secrets) {
                long rows = TestDb.count("control." + name + " t WHERE t::text LIKE '%" + secret + "%'");
                assertThat(rows).as("control.%s", name).isZero();
            }
        }
    }

    private static void awaitJob(UUID tenant) {
        Instant deadline = Instant.now().plusSeconds(90);
        while (true) {
            Object status = TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + tenant
                    + "' ORDER BY created_at DESC LIMIT 1");
            if ("SUCCEEDED".equals(status)) {
                return;
            }
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("job not finished: " + status);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }
}
