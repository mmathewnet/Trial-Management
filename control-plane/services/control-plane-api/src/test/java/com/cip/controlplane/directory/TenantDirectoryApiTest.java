package com.cip.controlplane.directory;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.SQLException;
import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import com.cip.controlplane.support.KeycloakIntegrationTest;
import com.cip.controlplane.support.KeycloakTestServer;
import com.cip.controlplane.support.PostgresTestDatabase;
import com.cip.controlplane.support.StubDataPlane;
import com.cip.controlplane.support.TestApi;
import com.cip.controlplane.support.TestDb;

import tools.jackson.databind.JsonNode;

/**
 * Internal tenant directory and the data plane's use of it (ADR-010, plan section 8).
 *
 * <p>Spec 001, task T14: TS-001-39, TS-001-43.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TenantDirectoryApiTest extends KeycloakIntegrationTest {

    private static final String DIRECTORY = "/internal/v1/tenant-directory/";

    @Value("${local.server.port}")
    private int port;

    private TestApi api;

    @BeforeEach
    void setUp() throws SQLException {
        PostgresTestDatabase.truncateControlTables();
        api = new TestApi(port);
    }

    @AfterEach
    void tearDown() {
        api.close();
    }

    // ----- TS-001-39 -----

    @Test
    @DisplayName("TS-001-39 dp-service reads a directory entry with status and infrastructure names")
    void serviceReadsEntry() {
        UUID id = api.createTenant("acme-labs", "Acme Labs", "admin@acme.example");

        HttpResponse<String> response = api.get(DIRECTORY + "acme-labs", KeycloakTestServer.clientToken("dp-service"));

        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        JsonNode entry = api.body(response);
        assertThat(entry.get("tenantId").asString()).isEqualTo(id.toString());
        assertThat(entry.get("status").asString()).isEqualTo("REQUESTED");
        assertThat(entry.get("schemaName").asString()).isEqualTo("tenant_acme_labs");
        assertThat(entry.get("dbRole").asString()).isEqualTo("tenant_acme_labs_rw");
        assertThat(entry.get("realmName").asString()).isEqualTo("t-acme-labs");
        assertThat(response.body()).doesNotContain("admin@acme.example");
    }

    @ParameterizedTest(name = "TS-001-39 {0} gets 403")
    @ValueSource(strings = {"pa-user", "ps-user", "crm-writer", "crm-reader", "tenant-admin"})
    @DisplayName("TS-001-39 end-user tokens, even a Platform admin's, and other clients get 403")
    void othersForbidden(String caller) {
        api.createTenant("acme-labs", "Acme Labs", "admin@acme.example");
        // A tenant realm is trusted only while its tenant is ACTIVE or SUSPENDED (spec 003 FR-003-4).
        TestDb.execute("UPDATE control.tenants SET status = 'ACTIVE' WHERE slug = 'acme-labs'");
        String token = switch (caller) {
            case "pa-user", "ps-user" -> KeycloakTestServer.platformUserToken(caller);
            case "tenant-admin" -> KeycloakTestServer.tenantUserToken("acme-labs");
            default -> KeycloakTestServer.clientToken(caller);
        };

        api.assertProblem(api.get(DIRECTORY + "acme-labs", token), 403, "forbidden");
    }

    @ParameterizedTest(name = "TS-001-39 slug \"{0}\" returns 404")
    @ValueSource(strings = {"nobody-here", "admin", "Bad_Slug", "a"})
    @DisplayName("TS-001-39 unknown, reserved and malformed slugs return the same 404")
    void notFound(String slug) {
        api.assertProblem(api.get(DIRECTORY + slug, KeycloakTestServer.clientToken("dp-service")), 404, "not-found");
    }

    // ----- TS-001-43 -----

    @Test
    @DisplayName("TS-001-43 the stub data plane learns tenant status only through the directory API")
    void stubDataPlaneUsesDirectory() throws Exception {
        api.createTenant("acme-labs", "Acme Labs", "admin@acme.example");

        try (StubDataPlane dataPlane = new StubDataPlane(URI.create("http://localhost:" + port), Duration.ofSeconds(2));
                HttpClient client = HttpClient.newHttpClient()) {
            // REQUESTED: known to the directory, not yet usable.
            assertThat(dataPlaneCall(client, dataPlane, "GET", "acme-labs").statusCode()).isEqualTo(403);
            assertThat(dataPlaneCall(client, dataPlane, "GET", "nobody-here").statusCode()).isEqualTo(404);
            assertThat(dataPlane.directory().find("acme-labs").orElseThrow().schemaName()).isEqualTo("tenant_acme_labs");
        }
    }

    private static HttpResponse<String> dataPlaneCall(HttpClient client, StubDataPlane dataPlane, String method,
            String slug) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create(dataPlane.url() + "/data"))
                .header(StubDataPlane.SLUG_HEADER, slug)
                .method(method, method.equals("GET") ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }
}
