package com.cip.controlplane.identity;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.MailpitTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.StubDataPlane;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.CreateTenantCommand;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * AC-003-2: a token from tenant A is refused for tenant B. Two tenants provisioned end to end (realm from the
 * template, first admin signed in), a stub data plane with {@code TenantTokenFilter}, and the control plane.
 *
 * <p>Spec 003, task T07: TS-003-02.
 */
@Tag("acceptance")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "cp.jobs.worker-enabled=true")
class TenantTokenIsolationTest extends KeycloakIntegrationTest {

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private TenantService tenantService;

    private HttpClient http;
    private StubDataPlane dataPlane;
    private String tokenA;
    private String tokenB;

    @BeforeAll
    void provisionTwoTenants() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
        MailpitTestServer.deleteAll();
        provision("iso-alpha", "admin@iso-alpha.example");
        provision("iso-beta", "admin@iso-beta.example");
        tokenA = KeycloakTestServer.signInAsFirstAdmin("t-iso-alpha", "admin@iso-alpha.example");
        tokenB = KeycloakTestServer.signInAsFirstAdmin("t-iso-beta", "admin@iso-beta.example");
        http = HttpClient.newHttpClient();
        dataPlane = new StubDataPlane(URI.create("http://localhost:" + port), Duration.ofSeconds(2), true);
    }

    @AfterAll
    void tearDown() {
        dataPlane.close();
        http.close();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    @Test
    @DisplayName("TS-003-02 tenant A's token on tenant B's subdomain → 401, nothing returned")
    void otherTenantRefused() throws Exception {
        HttpResponse<String> response = dataPlane("iso-beta", tokenA);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.body()).contains("/problems/unauthenticated").doesNotContain("\"ok\"");
        assertThat(dataPlane("iso-alpha", tokenB).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("TS-003-02 each tenant's token passes on its own subdomain; no token → 401")
    void ownTenantPasses() throws Exception {
        assertThat(dataPlane("iso-alpha", tokenA).statusCode()).isEqualTo(200);
        assertThat(dataPlane("iso-beta", tokenB).statusCode()).isEqualTo(200);
        assertThat(dataPlane("iso-alpha", null).statusCode()).isEqualTo(401);
    }

    @Test
    @DisplayName("TS-003-02 a provisioned tenant's token on the Platform API → 403")
    void platformApiForbidden() throws Exception {
        for (String path : new String[] {"/api/v1/tenants", "/api/v1/migrations/status", "/internal/v1/tenant-directory/iso-alpha"}) {
            HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header("Authorization", "Bearer " + tokenA).GET().build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(403);
        }
    }

    private HttpResponse<String> dataPlane(String slug, String token) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(dataPlane.url() + "/data"))
                .header(StubDataPlane.SLUG_HEADER, slug).GET();
        if (token != null) {
            request.header("Authorization", "Bearer " + token);
        }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private void provision(String slug, String email) {
        UUID id = tenantService.create(new CreateTenantCommand(slug, "Tenant " + slug, "growth", email)).tenantId();
        await(() -> "SUCCEEDED".equals(TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + id + "'")),
                slug + " provisioned");
    }

    private static void await(BooleanSupplier condition, String what) {
        Instant deadline = Instant.now().plusSeconds(90);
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
