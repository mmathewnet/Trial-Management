package com.cip.controlplane.identity;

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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.MailpitTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.StubDataPlane;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;

/**
 * AC-003-6 against a realm made by provisioning (plan 003 D11; spec 001 TS-001-03 used a hand-made realm): suspension
 * makes the tenant read-only and changes nothing in Keycloak. The stub data plane checks tokens
 * ({@code TenantTokenFilter}) and then the tenant status.
 *
 * <p>Spec 003, task T09: TS-003-06.
 */
@Tag("acceptance")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "cp.jobs.worker-enabled=true")
class SuspendedRealmTest extends KeycloakIntegrationTest {

    private static final String SLUG = "susp-labs";
    private static final String REALM = "t-" + SLUG;
    private static final String EMAIL = "admin@susp-labs.example";
    private static final Duration WINDOW = Duration.ofSeconds(60);

    @Value("${local.server.port}")
    private int port;

    private TestApi api;
    private HttpClient http;
    private StubDataPlane dataPlane;
    private String admin;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
        MailpitTestServer.deleteAll();
        api = new TestApi(port);
        http = HttpClient.newHttpClient();
        dataPlane = new StubDataPlane(URI.create("http://localhost:" + port), Duration.ofSeconds(2), true);
        admin = KeycloakTestServer.platformUserToken("pa-user");
    }

    @AfterEach
    void tearDown() {
        dataPlane.close();
        http.close();
        api.close();
        TestDb.dropTenantSchemasAndRoles();
        KeycloakTestServer.deleteTenantRealms();
    }

    @Test
    @DisplayName("TS-003-06 suspension: writes 403 tenant-suspended, reads pass, realm enabled, sign-in and refresh work; reactivation restores writes")
    void suspendedRealmStaysEnabled() throws Exception {
        UUID tenant = provision();
        KeycloakTestServer.Tokens session = KeycloakTestServer.firstAdminSignIn(REALM, EMAIL);
        assertThat(dataPlane("POST", session.access()).statusCode()).as("before suspension").isEqualTo(200);

        assertThat(api.post(TENANTS + "/" + tenant + ":suspend", admin, Map.of("reason", "Unpaid invoice")).statusCode())
                .isEqualTo(200);

        assertWithin(() -> dataPlane("POST", session.access()).statusCode() == 403, "writes refused");
        for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
            HttpResponse<String> response = dataPlane(method, session.access());
            assertThat(response.statusCode()).as(method).isEqualTo(403);
            assertThat(response.body()).contains("/problems/tenant-suspended");
        }
        assertThat(dataPlane("GET", session.access()).statusCode()).as("reads pass").isEqualTo(200);
        assertThat(KeycloakTestServer.realmEnabled(REALM)).as("realm still enabled").isTrue();
        KeycloakTestServer.Tokens fresh = KeycloakTestServer.firstAdminSignIn(REALM, EMAIL);
        assertThat(dataPlane("GET", fresh.access()).statusCode()).as("new sign-in works and reads").isEqualTo(200);
        assertThat(KeycloakTestServer.refreshWorks(REALM, session.refresh())).as("token refresh works").isTrue();

        assertThat(api.post(TENANTS + "/" + tenant + ":reactivate", admin, Map.of("reason", "Paid")).statusCode())
                .isEqualTo(200);

        assertWithin(() -> dataPlane("POST", fresh.access()).statusCode() == 200, "writes work again");
    }

    private UUID provision() {
        UUID id = api.createTenant(SLUG, "Suspension Labs", EMAIL);
        Instant deadline = Instant.now().plusSeconds(90);
        while (!"SUCCEEDED".equals(TestDb.value("SELECT status FROM control.jobs WHERE tenant_id = '" + id + "'"))) {
            if (Instant.now().isAfter(deadline)) {
                throw new AssertionError("tenant not provisioned");
            }
            sleep(100);
        }
        return id;
    }

    private HttpResponse<String> dataPlane(String method, String token) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(dataPlane.url() + "/data"))
                .header(StubDataPlane.SLUG_HEADER, SLUG)
                .header("Authorization", "Bearer " + token)
                .method(method, method.equals("GET") ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        try {
            return http.send(request, HttpResponse.BodyHandlers.ofString());
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static void assertWithin(BooleanSupplier condition, String what) {
        Instant deadline = Instant.now().plus(WINDOW);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            sleep(250);
        }
        throw new AssertionError(what + " not within " + WINDOW.toSeconds() + " s");
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
