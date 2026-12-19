package com.cip.controlplane.tenant.acceptance;

import static com.cip.controlplane.support.TestApi.TENANTS;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.StubDataPlane;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;
import com.cip.controlplane.tenant.application.TenantService;

/**
 * Suspension and reactivation end to end: control plane, tenant directory, client library in a stub data-plane
 * service, and the tenant's Keycloak realm (FR-001-5, FR-001-6 as decided on 19 Dec 2026: read-only suspension).
 * The directory cache is shortened to 2 s; its production limit of 60 s is checked by TS-001-21.
 *
 * <p>Spec 001, task T15: TS-001-03 (AC-001-3), TS-001-04 (AC-001-4).
 */
@Tag("acceptance")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SuspensionEndToEndTest extends KeycloakIntegrationTest {

    private static final Duration WINDOW = Duration.ofSeconds(60);
    private static final String SLUG = "e2e-labs";
    private static final List<String> WRITE_METHODS = List.of("POST", "PUT", "PATCH", "DELETE");
    /** Every tenant column except status, timestamps and version, which a status change may alter. */
    private static final String RECORD = "SELECT id, slug, display_name, plan_code, first_admin_email, schema_name, "
            + "db_role, realm_name, subdomain, created_at, created_by FROM control.tenants WHERE id = '%s'";

    @Value("${local.server.port}")
    private int port;

    @Autowired
    private TenantService tenantService;

    private TestApi api;
    private HttpClient http;
    private StubDataPlane dataPlane;
    private String admin;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
        http = HttpClient.newHttpClient();
        dataPlane = new StubDataPlane(URI.create("http://localhost:" + port), Duration.ofSeconds(2));
        admin = KeycloakTestServer.platformUserToken("pa-user");
    }

    @AfterEach
    void tearDown() {
        dataPlane.close();
        http.close();
        api.close();
    }

    @Test
    @DisplayName("TS-001-03 suspension makes the tenant read-only within 60 s; sign-in and sessions keep working")
    void suspensionMakesTenantReadOnly() throws Exception {
        UUID tenant = activeTenant();
        KeycloakTestServer.Tokens member = KeycloakTestServer.tenantUserSignIn(SLUG);
        for (String method : List.of("GET", "POST")) {
            assertThat(dataPlane(method)).as("before suspension: %s", method).isEqualTo(200);
        }
        List<Map<String, Object>> before = TestDb.rows(RECORD.formatted(tenant));

        assertThat(api.post(TENANTS + "/" + tenant + ":suspend", admin, Map.of("reason", "Unpaid invoice")).statusCode())
                .isEqualTo(200);

        assertWithin(WINDOW, () -> WRITE_METHODS.stream().allMatch(m -> dataPlane(m) == 403),
                "every data-plane write is refused");
        for (String method : WRITE_METHODS) {
            HttpResponse<String> response = dataPlaneResponse(method);
            assertThat(response.statusCode()).isEqualTo(403);
            assertThat(response.body()).contains("\"type\":\"/problems/tenant-suspended\"");
        }
        assertThat(dataPlane("GET")).as("reads still work").isEqualTo(200);
        assertThat(KeycloakTestServer.tenantUserSignIn(SLUG).access()).as("new sign-in works").isNotBlank();
        assertThat(KeycloakTestServer.refreshWorks("t-" + SLUG, member.refresh())).as("session kept").isTrue();
        assertThat(KeycloakTestServer.realmEnabled("t-" + SLUG)).as("realm stays enabled").isTrue();
        assertThat(TestDb.rows(RECORD.formatted(tenant))).as("tenant data untouched").isEqualTo(before);
    }

    @Test
    @DisplayName("TS-001-04 reactivation restores writes within 60 s and all data is intact")
    void reactivationRestoresWrites() throws Exception {
        UUID tenant = activeTenant();
        List<Map<String, Object>> before = TestDb.rows(RECORD.formatted(tenant));
        api.post(TENANTS + "/" + tenant + ":suspend", admin, Map.of("reason", "Unpaid invoice"));
        assertWithin(WINDOW, () -> dataPlane("POST") == 403, "suspension reaches the data plane");

        assertThat(api.post(TENANTS + "/" + tenant + ":reactivate", admin, Map.of("reason", "Paid")).statusCode())
                .isEqualTo(200);

        assertWithin(WINDOW, () -> WRITE_METHODS.stream().allMatch(m -> dataPlane(m) == 200),
                "every data-plane write works again");
        assertThat(dataPlane("GET")).isEqualTo(200);
        assertThat(KeycloakTestServer.tenantUserSignIn(SLUG).access()).isNotBlank();
        assertThat(TestDb.rows(RECORD.formatted(tenant))).as("tenant record equals its pre-suspension copy")
                .isEqualTo(before);
        assertThat(TestDb.rows("SELECT status FROM control.tenants WHERE id = '" + tenant + "'").get(0))
                .containsEntry("status", "ACTIVE");
    }

    // ----- helpers -----

    private UUID activeTenant() {
        UUID id = api.createTenant(SLUG, "End to End Labs", "admin@e2e.example");
        tenantService.markProvisioning(id);
        tenantService.markActive(id);
        return id;
    }

    private int dataPlane(String method) {
        return dataPlaneResponse(method).statusCode();
    }

    private HttpResponse<String> dataPlaneResponse(String method) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(dataPlane.url() + "/data"))
                .header(StubDataPlane.SLUG_HEADER, SLUG)
                .method(method, method.equals("GET") ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertWithin(Duration window, BooleanSupplier condition, String what) throws InterruptedException {
        Instant deadline = Instant.now().plus(window);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(250);
        }
        assertThat(condition.getAsBoolean()).as(what + " within " + window.toSeconds() + " s").isTrue();
    }
}
